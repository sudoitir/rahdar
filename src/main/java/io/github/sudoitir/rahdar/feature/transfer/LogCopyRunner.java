package io.github.sudoitir.rahdar.feature.transfer;

import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.PropertyValue;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings;
import io.github.sudoitir.rahdar.feature.messages.MessagePermissions;
import io.github.sudoitir.rahdar.feature.transfer.LogCursors.Cursor;
import io.github.sudoitir.rahdar.feature.transfer.LogTransferService.LogPlan;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunEntity;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunRepository;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSelection;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferProgress;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.PartitionRule;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditScope;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.jobs.BackgroundRuns;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerRelay;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogLink;
import io.github.sudoitir.rahdar.platform.broker.NodeCallLimiter;
import io.github.sudoitir.rahdar.platform.broker.SendInDoubtException;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Executes a log run (ADR-0243): a cursor over the partitions' pinned offsets. Each batch is at most 500 records or
 * 8 MiB, takes a permit on both clusters, is checked against what the operator still holds, and is written as it was
 * read. The cursor moves only after the target acknowledged the batch, and a batch is marked in doubt before it is
 * sent, so a crash leaves at most one batch to re-send, which the run reports as possibly duplicated.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class LogCopyRunner {

    static final String TOPIC = "transfer";
    static final int BATCH_RECORDS = 500;
    static final long BATCH_BYTES = 8L * 1024 * 1024;

    private final TransferRunRepository runs;
    private final LogCursors cursors;
    private final BrokerRelay relay;
    private final NodeCallLimiter limiter;
    private final OperatorHandoff handoff;
    private final AuditService audit;
    private final SseHub sse;
    private final BackgroundRuns background;
    private final ReplicaRegistry replicas;
    private final TransactionTemplate tx;
    private final SystemExtensions extensions;
    private final DeadLetterMappings mappings;
    private final ObjectMapper json;

    /** How a segment ended. */
    private record End(TransferState state, String error, CauseOf cause) {
        End(TransferState state, String error) {
            this(state, error, CauseOf.NEITHER);
        }
    }

    /** This replica no longer holds the run. */
    private static final class RunLost extends RuntimeException {
        RunLost(String why) {
            super(why, null, false, false);
        }
    }

    void start(UUID runId, Operator operator) {
        background.start(runId, operator, () -> execute(runId, operator));
    }

    boolean requestStop(UUID runId) {
        return background.requestStop(runId);
    }

    void signalStop(UUID runId) {
        background.signalStop(runId);
    }

    /**
     * The topic a record goes to on a re-drive: the one its headers name, else the mapping's single origin, else the one
     * the dead-letter topic's name gives (only reached when the operator acknowledged it at the preview); null when none
     * says, which leaves the record unsent. The topic is given in canonical form, of the source's kind.
     */
    static String targetOf(
            DeadLetterOrigins origins, Message record, String mappingOrigin, String nameOrigin, ResourceId like) {
        if (origins != null) {
            var named = origins.originTopic(headers(record));
            if (named.isPresent()) {
                return LogTransferService.topicOf(like, named.get()).format();
            }
        }
        return mappingOrigin != null ? mappingOrigin : nameOrigin;
    }

    /** Whether the record's own headers name its origin. */
    static boolean headerOrigin(DeadLetterOrigins origins, Message record) {
        return origins != null && origins.originTopic(headers(record)).isPresent();
    }

    /** Whether the record is a dead letter that holds only headers, so there is nothing to send back. */
    static boolean headersOnly(DeadLetterOrigins origins, Message record) {
        return origins != null && origins.headersOnly(record);
    }

    private static Map<String, byte[]> headers(Message record) {
        Map<String, byte[]> out = new HashMap<>();
        record.properties().forEach((name, value) -> {
            switch (value) {
                case PropertyValue.OfString s -> out.put(name, s.value().getBytes(StandardCharsets.UTF_8));
                case PropertyValue.OfBytes b -> out.put(name, b.value().toByteArray());
                default -> {
                    // A header that is not text or bytes names no topic.
                }
            }
        });
        return out;
    }

    private void execute(UUID runId, Operator operator) {
        TransferRunEntity run = runs.findById(runId).orElse(null);
        if (run == null) {
            return;
        }
        LogPlan plan = json.readValue(run.getSelection(), LogPlan.class);
        beginAudit(run, operator, plan);
        End end;
        CauseOf.Calls calls = new CauseOf.Calls();
        try {
            end = copy(run, plan, operator, calls);
        } catch (RunLost e) {
            log.warn("Log transfer {} is no longer executing on this replica ({})", runId, e.getMessage());
            return;
        } catch (SendInDoubtException e) {
            end = new End(
                    TransferState.FAILED,
                    "The target did not confirm a batch, so up to %d records may be on it already. Resume once the"
                                    .formatted(BATCH_RECORDS)
                            + " cluster answers; the batch is sent again and reported as possibly duplicated.");
        } catch (BrokerConnectionException e) {
            end = new End(
                    TransferState.FAILED,
                    "A cluster failed mid-run: " + e.getMessage() + " Resume once it answers.",
                    calls.of(e));
        } catch (RuntimeException e) {
            log.error("Log transfer {} stopped unexpectedly", runId, e);
            end = new End(TransferState.FAILED, "The run stopped unexpectedly: " + e.getMessage(), calls.of(e));
        }
        finish(runId, plan, end);
    }

    private End copy(TransferRunEntity run, LogPlan plan, Operator operator, CauseOf.Calls calls) {
        UUID runId = run.getId();
        ResourceId source = ResourceId.parse(plan.source());
        LogLink link = relay.logLink(run.getSourceClusterId(), source, run.getTargetClusterId());
        DeadLetterOrigins origins = extensions
                .forCluster(run.getSourceClusterId(), DeadLetterOrigins.class)
                .orElse(null);
        for (Cursor start : cursors.of(runId)) {
            Cursor cursor = start;
            if (cursor.possiblyDuplicated() > 0) {
                // Counted once: the doubt is cleared after the count is saved, so a resume that stops early adds
                // nothing.
                run.inDoubt(run.getInDoubt() + cursor.possiblyDuplicated());
                save(run);
                cursors.clearDoubt(runId, cursor.partition());
            }
            while (!cursor.done()) {
                End guard = guard(run, plan, operator);
                if (guard != null) {
                    return guard;
                }
                Cursor at = cursor;
                List<Message> page = calls.source(() ->
                        link.read(at.partition(), at.next(), (int) Math.min(BATCH_RECORDS, at.until() - at.next())));
                if (page.isEmpty()) {
                    long goneUpTo = calls.source(() -> goneUpTo(run, source, at));
                    if (goneUpTo <= cursor.next()) {
                        return new End(
                                TransferState.INTERRUPTED,
                                "The source returned no records at offset %d of partition %d, which it still holds. Resume to read again."
                                        .formatted(cursor.next(), cursor.partition()),
                                CauseOf.SOURCE);
                    }
                    // Retention removed this part of the span since the preview.
                    long gone = goneUpTo - cursor.next();
                    cursors.advance(runId, cursor.partition(), goneUpTo, 0, gone, null);
                    run.notTransferred(gone);
                    save(run);
                    cursor = refreshed(runId, cursor.partition());
                    continue;
                }
                cursor = batch(run, plan, link, origins, cursor, page, calls);
                save(run);
                publish(run, plan);
            }
        }
        return null;
    }

    /**
     * How far an empty read proves the span is gone: up to the partition's start when that has moved past the cursor,
     * up to the span's end when the partition ends before the cursor; the cursor itself when the read proves nothing.
     */
    private long goneUpTo(TransferRunEntity run, ResourceId source, Cursor cursor) {
        return extensions
                .forCluster(run.getSourceClusterId(), LogBounds.class)
                .map(bounds -> bounds.of(run.getSourceClusterId(), source, cursor.partition()))
                .map(b -> b.start() > cursor.next()
                        ? Math.min(cursor.until(), b.start())
                        : b.end() <= cursor.next() ? cursor.until() : cursor.next())
                .orElse(cursor.next());
    }

    /** What one page makes of a batch: the records to send with their topics, and what it could not send. */
    record Slice(
            List<Message> send,
            List<ResourceId> targets,
            long bytes,
            long missing,
            long unresolved,
            long headersOnly,
            Long firstUnresolved,
            long until) {}

    /**
     * The batch a page holds. A record no topic is known for is counted unresolved and never sent, and so is one for a
     * topic the preview did not list: the operator's right to publish is checked for the listed ones. Neither is a dead
     * letter that holds only headers sent; no later run could send it either, so it does not hold back the re-driven mark.
     */
    static Slice slice(LogPlan plan, Cursor cursor, List<Message> page, DeadLetterOrigins origins, ResourceId source) {
        long expected = cursor.next();
        long missing = 0;
        long unresolved = 0;
        long headersOnly = 0;
        Long firstUnresolved = null;
        long bytes = 0;
        long last = cursor.next() - 1;
        List<Message> send = new ArrayList<>();
        List<ResourceId> targets = new ArrayList<>();
        for (Message record : page) {
            long offset = Long.parseLong(record.ref().position());
            if (offset >= cursor.until()) {
                break;
            }
            if (bytes + record.body().size() > BATCH_BYTES && !send.isEmpty()) {
                break;
            }
            missing += Math.max(0, offset - expected);
            expected = offset + 1;
            last = offset;
            if (!selected(plan.selection(), cursor.partition(), offset)) {
                continue;
            }
            if (plan.purpose() == LogPurpose.REDRIVE && headersOnly(origins, record)) {
                headersOnly++;
                continue;
            }
            String topic = plan.purpose() == LogPurpose.REDRIVE
                    ? targetOf(origins, record, plan.mappingOrigin(), plan.nameOrigin(), source)
                    : plan.targetTopic();
            if (topic == null || (plan.purpose() == LogPurpose.REDRIVE && !previewed(plan, topic))) {
                unresolved++;
                if (firstUnresolved == null) {
                    firstUnresolved = offset;
                }
                continue;
            }
            send.add(record);
            targets.add(ResourceId.parse(topic));
            bytes += record.body().size();
        }
        return new Slice(send, targets, bytes, missing, unresolved, headersOnly, firstUnresolved, last + 1);
    }

    private static boolean previewed(LogPlan plan, String topic) {
        return plan.targets().stream().anyMatch(target -> target.topic().equals(topic));
    }

    /** The offset up to which a finished span counts as re-driven: never past the first record left unresolved. */
    static long redrivenThrough(Cursor cursor) {
        return cursor.unresolvedFrom() == null ? cursor.until() : Math.min(cursor.until(), cursor.unresolvedFrom());
    }

    private Cursor batch(
            TransferRunEntity run,
            LogPlan plan,
            LogLink link,
            DeadLetterOrigins origins,
            Cursor cursor,
            List<Message> page,
            CauseOf.Calls calls) {
        UUID runId = run.getId();
        ResourceId source = ResourceId.parse(plan.source());
        Slice slice = slice(plan, cursor, page, origins, source);
        List<Message> send = slice.send();
        List<ResourceId> targets = slice.targets();
        long copied = 0;
        long missing = slice.missing() + slice.unresolved() + slice.headersOnly();
        long bytes = slice.bytes();
        long until = slice.until();
        if (!send.isEmpty()) {
            cursors.inDoubt(runId, cursor.partition(), until);
            for (int i = 0; i < send.size(); i++) {
                ResourceId to = targets.get(i);
                Message record = send.get(i);
                calls.target(
                        () -> link.write(to, plan.rule() == PartitionRule.KEEP ? cursor.partition() : null, record));
                copied++;
            }
        }
        cursors.advance(runId, cursor.partition(), until, copied, missing, slice.firstUnresolved());
        run.delivered(copied, bytes, Instant.now());
        run.notTransferred(missing);
        return refreshed(runId, cursor.partition());
    }

    private Cursor refreshed(UUID runId, int partition) {
        return cursors.of(runId).stream()
                .filter(c -> c.partition() == partition)
                .findFirst()
                .orElseThrow();
    }

    static boolean selected(LogSelection selection, int partition, long offset) {
        return selection.ids() == null
                || selection.ids().stream().anyMatch(i -> i.partition() == partition && i.offset() == offset);
    }

    /** Before every batch: a stop asked, a lost heartbeat, a permission withdrawn; then a permit on each cluster. */
    private End guard(TransferRunEntity run, LogPlan plan, Operator operator) {
        if (!replicas.heartbeatFresh()) {
            throw new RunLost("this replica's heartbeat has lapsed");
        }
        if (stopAsked(run.getId())) {
            return new End(TransferState.STOPPED, "Stopped by the operator.");
        }
        String who = operator.actor().displayName();
        ResourceId source = ResourceId.parse(plan.source());
        if (!handoff.stillHolds(
                operator,
                run.getSourceClusterId(),
                ResourceRef.destination(source.name()),
                MessagePermissions.MESSAGE_READ)) {
            return new End(
                    TransferState.STOPPED,
                    "The permission %s on the source topic was withdrawn from %s, so the run stopped."
                            .formatted(MessagePermissions.MESSAGE_READ, who));
        }
        for (var target : plan.targets()) {
            ResourceId topic = ResourceId.parse(target.topic());
            if (!handoff.stillHolds(
                    operator,
                    run.getTargetClusterId(),
                    ResourceRef.destination(topic.name()),
                    MessagePermissions.MESSAGE_PRODUCE)) {
                return new End(
                        TransferState.STOPPED,
                        "The permission %s on topic %s was withdrawn from %s, so the run stopped."
                                .formatted(MessagePermissions.MESSAGE_PRODUCE, topic.name(), who),
                        CauseOf.TARGET);
            }
        }
        limiter.acquire(run.getSourceClusterId().toString(), 1, TOPIC);
        limiter.acquire(run.getTargetClusterId().toString(), 1, TOPIC);
        return null;
    }

    private boolean stopAsked(UUID runId) {
        if (background.stopRequested(runId)) {
            return true;
        }
        if (runs.existsByIdAndStopRequestedAtIsNotNull(runId)) {
            background.requestStop(runId);
            return true;
        }
        return false;
    }

    private void save(TransferRunEntity run) {
        boolean held = Boolean.TRUE.equals(tx.execute(status -> {
            if (runs.fence(run.getId(), replicas.id()) == 0) {
                return false;
            }
            runs.save(run);
            return true;
        }));
        if (!held) {
            throw new RunLost("the run was taken over");
        }
    }

    private void publish(TransferRunEntity run, LogPlan plan) {
        List<Cursor> rows = cursors.of(run.getId());
        LogTransferProgress progress = new LogTransferProgress(
                run.getId(),
                run.getState(),
                rows.stream().mapToLong(Cursor::copied).sum(),
                rows.stream().mapToLong(Cursor::missing).sum(),
                run.getInDoubt(),
                run.getEstimate());
        ResourceId source = ResourceId.parse(plan.source());
        sse.publishAbout(run.getSourceClusterId(), TOPIC, progress, List.of(), List.of(source.name()));
        if (!run.getTargetClusterId().equals(run.getSourceClusterId())) {
            sse.publishAbout(
                    run.getTargetClusterId(),
                    TOPIC,
                    progress,
                    List.of(),
                    plan.targets().stream()
                            .map(t -> ResourceId.parse(t.topic()).name())
                            .toList());
        }
    }

    /** The audit event on the source cluster and its linked event on the target: spans and target ends, no content. */
    private void beginAudit(TransferRunEntity run, Operator operator, LogPlan plan) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("runId", run.getId().toString());
        params.put("purpose", plan.purpose().name());
        params.put("source", plan.source());
        params.put(
                "targets",
                plan.targets().stream().map(t -> t.topic() + ":" + t.count()).toList());
        params.put("targetClusterId", run.getTargetClusterId().toString());
        params.put(
                "spans",
                plan.spans().stream()
                        .map(s -> s.partition() + ":" + s.from() + "-" + s.until())
                        .toList());
        params.put("targetEndBefore", plan.targetEndBefore());
        params.put("estimate", run.getEstimate());
        ResourceId source = ResourceId.parse(plan.source());
        AuditEvent first = audit.begin(
                operator.actor(),
                LogTransferService.AUDIT_ACTION,
                "DESTINATION",
                source.name(),
                run.getSourceClusterId(),
                null,
                params,
                false);
        Long second = null;
        if (!run.getTargetClusterId().equals(run.getSourceClusterId())) {
            // A cross-cluster run writes one event per cluster, each naming the other.
            AuditEvent target = ScopedValue.where(AuditScope.PARENT, first.getId())
                    .call(() -> audit.begin(
                            operator.actor(),
                            LogTransferService.AUDIT_ACTION + ".in",
                            "DESTINATION",
                            plan.targets().isEmpty()
                                    ? source.name()
                                    : ResourceId.parse(plan.targets().getFirst().topic())
                                            .name(),
                            run.getTargetClusterId(),
                            null,
                            params,
                            false));
            second = target.getId();
        }
        run.attachAudit(first.getId(), second);
        save(run);
    }

    private void finish(UUID runId, LogPlan plan, End ended) {
        TransferRunEntity run = runs.findById(runId).orElseThrow();
        End end = ended;
        if (end == null) {
            end = new End(null, null);
        }
        List<Cursor> rows = cursors.of(runId);
        long copied = rows.stream().mapToLong(Cursor::copied).sum();
        long missing = rows.stream().mapToLong(Cursor::missing).sum();
        TransferState state =
                end.state() != null ? end.state() : (missing > 0 ? TransferState.PARTIAL : TransferState.DONE);
        if (state == TransferState.STOPPED && background.stoppedForShutdown(runId)) {
            state = TransferState.INTERRUPTED;
        }
        recordEndsAfter(run, plan);
        if ((state == TransferState.DONE || state == TransferState.PARTIAL) && plan.wholeRange()) {
            Map<Integer, Long> through = new HashMap<>();
            rows.forEach(c -> through.put(c.partition(), redrivenThrough(c)));
            mappings.redriven(run.getSourceClusterId(), plan.source(), through);
        }
        boolean across = !run.getSourceClusterId().equals(run.getTargetClusterId());
        run.finish(state, end.error(), null, end.cause().audited(across), Instant.now());
        try {
            save(run);
        } catch (RunLost e) {
            log.warn("Log transfer {} was taken over before it finished", runId);
            return;
        }
        String counts = "copied %d, missing %d, possibly duplicated %d".formatted(copied, missing, run.getInDoubt());
        String reason = end.error();
        finishEvent(
                run.getAuditEventId(),
                state,
                copied,
                reason == null
                        ? CauseOf.NEITHER.onSource(counts, across)
                        : counts + ": " + end.cause().onSource(reason, across));
        finishEvent(
                run.getTargetAuditEventId(),
                state,
                copied,
                reason == null
                        ? CauseOf.NEITHER.onTarget(counts, across)
                        : counts + ": " + end.cause().onTarget(reason, across));
        publish(run, plan);
    }

    private void finishEvent(Long id, TransferState state, long copied, String note) {
        if (id == null) {
            return;
        }
        audit.byId(id).ifPresent(event -> {
            if (state == TransferState.DONE) {
                audit.succeed(event, copied);
            } else if (copied > 0) {
                audit.failPartial(event, copied, note);
            } else {
                audit.fail(event, note);
            }
        });
    }

    private void recordEndsAfter(TransferRunEntity run, LogPlan plan) {
        try {
            if (plan.targets().isEmpty()) {
                return;
            }
            ResourceId first = ResourceId.parse(plan.targets().getFirst().topic());
            extensions
                    .forCluster(run.getTargetClusterId(), LogBounds.class)
                    .ifPresent(bounds -> bounds.partitions(run.getTargetClusterId(), first)
                            .forEach((partition, b) -> cursors.endAfter(run.getId(), partition, b.end())));
        } catch (RuntimeException e) {
            log.debug("Target ends after log transfer {} unread: {}", run.getId(), e.toString());
        }
    }

    /** A blob's text, for tests and logs that name a header. */
    static String text(Blob blob) {
        return new String(blob.toByteArray(), StandardCharsets.UTF_8);
    }
}
