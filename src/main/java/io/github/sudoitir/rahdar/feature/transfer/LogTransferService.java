package io.github.sudoitir.rahdar.feature.transfer;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.NameOrigin;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings.Mapped;
import io.github.sudoitir.rahdar.feature.messages.FilterGovernance;
import io.github.sudoitir.rahdar.feature.messages.MessagePermissions;
import io.github.sudoitir.rahdar.feature.messages.MessagesProblems;
import io.github.sudoitir.rahdar.feature.transfer.LogCursors.Cursor;
import io.github.sudoitir.rahdar.feature.transfer.TransferService.TransferExecuteParams;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunEntity;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunRepository;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogEnd;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSelection;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogSpan;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTarget;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferPreviewRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferRunView;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.PartitionRule;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.RecordId;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.RecordRange;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.Resolution;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.Finding;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.FindingKind;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferExecuteRequest;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CoreProblems;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard.ClusterRequirement;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerRelay;
import io.github.sudoitir.rahdar.platform.broker.BrokerSettings;
import io.github.sudoitir.rahdar.platform.broker.BulkCapExceededException;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.LogLink;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Copy and re-drive on a partitioned log (ADR-0243): preview freezes the partitions' ends, resolves where each record
 * goes and checks both clusters; execute passes the approval gate and hands the run to {@link LogCopyRunner}. A log
 * is append-only, so a run never removes anything, cannot be returned, and a move is refused.
 */
@Service
@RequiredArgsConstructor
public class LogTransferService {

    static final Duration PREVIEW_LIFETIME = Duration.ofMinutes(10);
    static final String ANOTHER_CLUSTER = "another Kafka cluster";
    static final String AUDIT_ACTION = "message.transfer";
    static final String RETURN_UNAVAILABLE = "A copy on a log cannot be returned: the target keeps its records.";
    private static final String MOVE_CAPABILITY = "messages.move";
    private static final String APPEND_ONLY =
            "A Kafka log is append-only: a record cannot be removed from it, so it cannot be moved or deleted."
                    + " Copy it to another topic instead.";
    private static final String MASKED_SOURCE =
            "This copy writes records to a topic that is not where they came from, and the source's content"
                    + " is masked for you, so a copy would carry values you cannot read. Ask for unmasked"
                    + " read on the source.";
    private static final int PAGE = 500;
    private static final long SCAN_CAP = 200_000;

    private final TransferRunRepository runs;
    private final LogCursors cursors;
    private final LogCopyRunner runner;
    private final ClusterAccessGuard access;
    private final ClusterKinds kinds;
    private final ClusterEnvironmentIndex clusters;
    private final SystemExtensions extensions;
    private final BrokerMessages messages;
    private final BrokerRelay relay;
    private final DeadLetterMappings mappings;
    private final FilterGovernance governance;
    private final OperationGate gate;
    private final OperatorHandoff handoff;
    private final ActorResolver actors;
    private final SettingsService settings;
    private final ReplicaRegistry replicas;
    private final ObjectMapper json;
    private final DeadLetterConventions conventions;

    /** What a run was planned to do, kept with it as JSON so execute reads exactly what the preview froze. */
    record LogPlan(
            LogPurpose purpose,
            String source,
            UUID targetClusterId,
            String targetTopic,
            boolean keepPartitions,
            PartitionRule rule,
            String ruleWords,
            LogSelection selection,
            List<LogSpan> spans,
            List<LogTarget> targets,
            long unresolved,
            String mappingOrigin,
            boolean wholeRange,
            Map<Integer, Long> targetEndBefore,
            @JsonInclude(JsonInclude.Include.NON_NULL) String nameOrigin,
            @JsonInclude(JsonInclude.Include.NON_NULL) String nameRule,
            @JsonInclude(JsonInclude.Include.NON_NULL) Long headersOnly) {}

    // ---- preview ----------------------------------------------------------------

    public LogTransferRunView preview(UUID clusterId, LogTransferPreviewRequest request) {
        if (request.mode() == TransferMode.MOVE) {
            throw new ConflictException(
                    TransferProblems.APPEND_ONLY,
                    messages.unavailableBecause(clusterId, MOVE_CAPABILITY).orElse(APPEND_ONLY));
        }
        ResourceId source = parse(request.source(), "source");
        UUID targetCluster = request.targetClusterId();
        requireLog(clusterId, source);
        // A target cluster the caller cannot see is not there, and is never named.
        access.requireVisible(targetCluster);
        if (!kinds.systemId(clusterId).equals(kinds.systemId(targetCluster))) {
            throw new ConflictException(
                    TransferProblems.DIFFERENT_SYSTEM,
                    "A copy stays within one system: the source runs %s and the target %s."
                            .formatted(kinds.systemName(clusterId), kinds.systemName(targetCluster)));
        }
        ResourceId fixedTarget = request.targetTopic() == null ? null : parse(request.targetTopic(), "targetTopic");
        List<ClusterRequirement> requirements = new ArrayList<>();
        requirements.add(read(clusterId, source));
        if (fixedTarget != null) {
            requirements.add(produce(targetCluster, fixedTarget));
        }
        access.requireClusters(requirements);
        if (request.purpose() == LogPurpose.COPY && fixedTarget == null) {
            throw new IllegalArgumentException("A copy names the topic it goes to.");
        }
        if (request.selection().filter() != null
                && !request.selection().filter().isBlank()) {
            throw new IllegalArgumentException(
                    "A filter is not offered with a copy yet: copy a range or the records you selected.");
        }
        LogBounds bounds = extensions.require(clusterId, LogBounds.class);
        SortedMap<Integer, Bounds> ends = bounds.partitions(clusterId, source);
        boolean cross = !clusterId.equals(targetCluster);
        List<Finding> findings = new ArrayList<>();
        if (carriesMasked(request.purpose(), cross, clusterId, source)) {
            findings.add(new Finding(FindingKind.REFUSE, "masked-source", MASKED_SOURCE, null));
        }
        Mapped mapping = mappings.mappingOf(clusterId, source.format()).orElse(null);
        // The topic's name gives an origin only when no mapping stands for it.
        NameOrigin named = request.purpose() == LogPurpose.REDRIVE && mapping == null
                ? conventions.nameOrigin(clusterId, source.format()).orElse(null)
                : null;
        List<LogSpan> spans = spans(clusterId, source, request, ends, mapping, findings);
        LogLink link = relay.logLink(clusterId, source, targetCluster);
        Targets resolved = request.purpose() == LogPurpose.REDRIVE
                ? redriveTargets(clusterId, targetCluster, source, request, spans, link, mapping, named, findings)
                : copyTarget(targetCluster, fixedTarget, spans, findings);
        spans = resolved.spans();
        Rule rule = rule(ends, targetCluster, request, resolved, findings);
        if (source.equals(fixedTarget) && clusterId.equals(targetCluster)) {
            findings.add(new Finding(
                    FindingKind.REFUSE, "same-topic", "The source and the target are the same topic.", null));
        }
        Long estimate = estimate(request.selection(), spans);
        Map<Integer, Long> targetEnd = rule.targetEnds();
        boolean whole = request.purpose() == LogPurpose.REDRIVE
                && request.selection().range() != null
                && request.selection().range().partition() == null
                && request.selection().range().untilOffset() == null
                && request.selection().range().untilTime() == null;
        LogPlan plan = new LogPlan(
                request.purpose(),
                source.format(),
                targetCluster,
                fixedTarget == null ? null : fixedTarget.format(),
                request.keepPartitions(),
                rule.rule(),
                rule.words(),
                request.selection(),
                spans,
                resolved.targets(),
                resolved.unresolved(),
                mapping == null ? null : mapping.singleOrigin().orElse(null),
                whole,
                targetEnd,
                named == null ? null : named.origin(),
                named == null ? null : named.pattern(),
                resolved.headersOnly() == 0 ? null : resolved.headersOnly());
        Instant now = Instant.now();
        String planJson = json.writeValueAsString(plan);
        TransferRunEntity run = TransferRunEntity.builder()
                .mode(TransferMode.COPY)
                .engine(TransferRunEntity.ENGINE_LOG)
                .purpose(request.purpose().name())
                .sourceClusterId(clusterId)
                .sourceQueue(source.format())
                .targetClusterId(targetCluster)
                .targetQueue(fixedTarget == null ? null : fixedTarget.format())
                .selection(planJson)
                .findings(json.writeValueAsString(findings))
                .t0(now)
                .planHash(hash(planJson))
                .estimate(estimate)
                .username(actors.resolve().displayName())
                .previewedBy(actors.resolve().userId())
                .createdAt(now)
                .expiresAt(now.plus(PREVIEW_LIFETIME))
                .build();
        run = runs.save(run);
        for (LogSpan span : spans) {
            cursors.create(run.getId(), span.partition(), span.from(), span.until(), targetEnd.get(span.partition()));
        }
        return view(run);
    }

    record Targets(
            List<LogTarget> targets, long unresolved, long headersOnly, Set<ResourceId> topics, List<LogSpan> spans) {}

    record Rule(PartitionRule rule, String words, Map<Integer, Long> targetEnds) {}

    /** A copy to another topic carries the source's values, so the caller must read them unmasked. */
    private boolean carriesMasked(LogPurpose purpose, boolean cross, UUID clusterId, ResourceId source) {
        return (purpose == LogPurpose.COPY || cross) && !governance.clearAccess(clusterId, source.name());
    }

    /** The masked-source check again, for the caller now: the preview's finding belongs to whoever previewed. */
    void requireClearSource(TransferRunEntity run) {
        LogPlan plan = plan(run);
        boolean cross = !run.getSourceClusterId().equals(run.getTargetClusterId());
        if (carriesMasked(plan.purpose(), cross, run.getSourceClusterId(), ResourceId.parse(plan.source()))) {
            throw new TransferRefusedException(TransferProblems.TRANSFER_REFUSED, MASKED_SOURCE);
        }
    }

    private Targets copyTarget(UUID targetCluster, ResourceId target, List<LogSpan> spans, List<Finding> findings) {
        long count = spans.stream().mapToLong(s -> s.until() - s.from()).sum();
        if (!exists(targetCluster, target)) {
            findings.add(missing(target));
        }
        return new Targets(List.of(new LogTarget(target.format(), count, null)), 0, 0, Set.of(target), spans);
    }

    private Targets redriveTargets(
            UUID clusterId,
            UUID targetCluster,
            ResourceId source,
            LogTransferPreviewRequest request,
            List<LogSpan> spans,
            LogLink link,
            Mapped mapping,
            NameOrigin named,
            List<Finding> findings) {
        Map<TargetKey, long[]> counts = new LinkedHashMap<>();
        String mappingOrigin = mapping == null ? null : mapping.singleOrigin().orElse(null);
        String nameOrigin = named == null ? null : named.origin();
        DeadLetterOrigins origins =
                extensions.forCluster(clusterId, DeadLetterOrigins.class).orElse(null);
        long unresolved = 0;
        long headersOnly = 0;
        long scanned = 0;
        List<LogSpan> read = new ArrayList<>();
        for (LogSpan span : spans) {
            long next = span.from();
            while (next < span.until() && scanned < SCAN_CAP) {
                List<Message> page = link.read(span.partition(), next, (int) Math.min(PAGE, span.until() - next));
                if (page.isEmpty()) {
                    break;
                }
                for (Message record : page) {
                    long offset = Long.parseLong(record.ref().position());
                    if (offset >= span.until()) {
                        break;
                    }
                    scanned++;
                    next = offset + 1;
                    if (!selected(request.selection(), span.partition(), offset)) {
                        continue;
                    }
                    if (LogCopyRunner.headersOnly(origins, record)) {
                        headersOnly++;
                        continue;
                    }
                    String topic = LogCopyRunner.targetOf(origins, record, mappingOrigin, nameOrigin, source);
                    if (topic == null) {
                        unresolved++;
                    } else {
                        Resolution how = LogCopyRunner.headerOrigin(origins, record)
                                ? Resolution.HEADER
                                : mappingOrigin != null ? Resolution.MAPPING : Resolution.NAME;
                        counts.computeIfAbsent(new TargetKey(topic, how), k -> new long[1])[0]++;
                    }
                }
            }
            // At the limit the run ends where the preview did, so it sends nothing whose topic was not checked.
            long until = scanned >= SCAN_CAP ? next : span.until();
            if (until > span.from()) {
                read.add(new LogSpan(span.partition(), span.from(), until));
            }
        }
        boolean cutShort = !read.equals(spans);
        List<LogTarget> targets = new ArrayList<>();
        Set<ResourceId> topics = new LinkedHashSet<>();
        List<ClusterRequirement> produce = new ArrayList<>();
        long byName = 0;
        for (Map.Entry<TargetKey, long[]> entry : counts.entrySet()) {
            TargetKey key = entry.getKey();
            ResourceId id = ResourceId.parse(key.topic());
            targets.add(new LogTarget(key.topic(), entry.getValue()[0], key.how()));
            if (key.how() == Resolution.NAME) {
                byName += entry.getValue()[0];
            }
            if (topics.add(id)) {
                produce.add(produce(targetCluster, id));
                if (!exists(targetCluster, id)) {
                    findings.add(missing(id));
                }
            }
        }
        access.requireClusters(produce);
        if (headersOnly > 0) {
            findings.add(headersOnly(headersOnly, targets.isEmpty() && !cutShort));
        }
        if (cutShort) {
            findings.add(cutShort(targets.isEmpty()));
        }
        if (targets.isEmpty() && !cutShort && (unresolved > 0 || headersOnly == 0)) {
            findings.add(new Finding(
                    FindingKind.REFUSE,
                    "no-origin",
                    "None of these records says where it came from, no mapping names a single origin topic, and the"
                            + " topic's name gives none that exists. Add the topic with its origin first.",
                    null));
        } else if (unresolved > 0) {
            findings.add(new Finding(
                    FindingKind.WARN,
                    "unresolved-records",
                    unresolved + " records say nothing about their origin and are not sent.",
                    null));
        }
        if (byName > 0) {
            findings.add(new Finding(
                    FindingKind.WARN,
                    "name-resolved-records",
                    byName + " records name no origin. They go to "
                            + ResourceId.parse(nameOrigin).name() + ", read from this topic's name by the rule "
                            + named.pattern() + ".",
                    null));
        }
        return new Targets(targets, unresolved, headersOnly, topics, read);
    }

    private static Finding cutShort(boolean nothingToSend) {
        String read = "The preview reads " + SCAN_CAP + " records at most";
        return nothingToSend
                ? new Finding(FindingKind.REFUSE, "preview-limit", read + ", and none of them can be sent.", null)
                : new Finding(
                        FindingKind.WARN,
                        "preview-limit",
                        read + ", so this run covers only those. The later ones need another re-drive.",
                        null);
    }

    /** Sending such a dead letter would put an empty record on the topic it came from, so it is never sent. */
    private static Finding headersOnly(long count, boolean nothingToSend) {
        return new Finding(
                nothingToSend ? FindingKind.REFUSE : FindingKind.WARN,
                "headers-only-records",
                count + (count == 1 ? " dead letter holds" : " dead letters hold")
                        + " only headers, not the original record, so there is nothing to send. The original may still"
                        + " be in the topic it came from.",
                null);
    }

    /** A re-drive target and how its records were resolved: one topic may appear once for each way. */
    private record TargetKey(String topic, Resolution how) {}

    /** Keeping partitions needs the same count: a write to a partition the target lacks would fail mid-run. */
    static Finding partitionCountDiffers(int source, SortedMap<String, Integer> targets) {
        String differing = targets.entrySet().stream()
                .map(t -> t.getKey() + " has " + t.getValue())
                .collect(Collectors.joining(", "));
        return new Finding(
                FindingKind.REFUSE,
                "partition-count-differs",
                "The source has %d partitions and %s, so partitions cannot be kept. Copy without keeping them and each record goes to the partition its key hashes to."
                        .formatted(source, differing),
                null);
    }

    /**
     * How records find their partition on the target. A re-drive may write to several topics, so partitions are kept
     * only when every one of them has as many as the source.
     */
    Rule rule(
            SortedMap<Integer, Bounds> ends,
            UUID targetCluster,
            LogTransferPreviewRequest request,
            Targets resolved,
            List<Finding> findings) {
        Map<Integer, Long> targetEnds = new LinkedHashMap<>();
        // A topic that does not exist is already a finding of its own.
        List<ResourceId> existing =
                resolved.topics().stream().filter(t -> exists(targetCluster, t)).toList();
        SortedMap<String, Integer> differing = new TreeMap<>();
        for (ResourceId topic : existing) {
            SortedMap<Integer, Bounds> target =
                    extensions.require(targetCluster, LogBounds.class).partitions(targetCluster, topic);
            if (topic.equals(existing.getFirst())) {
                target.forEach((p, b) -> targetEnds.put(p, b.end()));
            }
            if (target.size() != ends.size()) {
                differing.put(topic.name(), target.size());
            }
        }
        if (request.keepPartitions() && !differing.isEmpty()) {
            findings.add(partitionCountDiffers(ends.size(), differing));
        }
        if (request.keepPartitions() && !existing.isEmpty() && differing.isEmpty()) {
            String topics = existing.size() == 1 ? "both topics have " : "all topics have ";
            return new Rule(PartitionRule.KEEP, "Keeps partitions: " + topics + ends.size() + ".", targetEnds);
        }
        return new Rule(PartitionRule.BY_KEY, "Each record goes to the partition its key hashes to.", targetEnds);
    }

    private List<LogSpan> spans(
            UUID clusterId,
            ResourceId source,
            LogTransferPreviewRequest request,
            SortedMap<Integer, Bounds> ends,
            Mapped mapping,
            List<Finding> findings) {
        LogSelection selection = request.selection();
        if ((selection.ids() == null) == (selection.range() == null)) {
            throw new IllegalArgumentException("Select either record ids or a range.");
        }
        List<LogSpan> spans = new ArrayList<>();
        if (selection.ids() != null) {
            Map<Integer, long[]> byPartition = new TreeMap<>();
            for (RecordId id : selection.ids()) {
                Bounds b = ends.get(id.partition());
                if (b == null || id.offset() < b.start() || id.offset() >= b.end()) {
                    throw new IllegalArgumentException(
                            "Record %d/%d is not in the topic.".formatted(id.partition(), id.offset()));
                }
                long[] span = byPartition.computeIfAbsent(id.partition(), p -> new long[] {Long.MAX_VALUE, -1});
                span[0] = Math.min(span[0], id.offset());
                span[1] = Math.max(span[1], id.offset() + 1);
            }
            byPartition.forEach((p, s) -> spans.add(new LogSpan(p, s[0], s[1])));
            return spans;
        }
        RecordRange range = selection.range();
        LogLink link = relay.logLink(clusterId, source, clusterId);
        boolean explicit = range.fromOffset() != null || range.fromTime() != null;
        for (Map.Entry<Integer, Bounds> e : ends.entrySet()) {
            if (range.partition() != null && !range.partition().equals(e.getKey())) {
                continue;
            }
            Bounds b = e.getValue();
            long from = b.start();
            if (range.fromOffset() != null) {
                from = Math.max(from, range.fromOffset());
            } else if (range.fromTime() != null) {
                from = link.offsetAt(e.getKey(), range.fromTime()).orElse(b.end());
            } else if (request.purpose() == LogPurpose.REDRIVE && mapping != null) {
                from = Math.max(from, mapping.watermark(e.getKey()));
            }
            long until = b.end();
            if (range.untilOffset() != null) {
                until = Math.min(until, range.untilOffset());
            } else if (range.untilTime() != null) {
                until = link.offsetAt(e.getKey(), range.untilTime()).orElse(b.end());
            }
            if (explicit
                    && mapping != null
                    && from < mapping.watermark(e.getKey())
                    && request.purpose() == LogPurpose.REDRIVE
                    && findings.stream().noneMatch(f -> f.code().equals("redrive-overlap"))) {
                findings.add(new Finding(
                        FindingKind.WARN,
                        "redrive-overlap",
                        "Part of this span was re-driven before. Running it again sends those records a second time.",
                        null));
            }
            if (from < until) {
                spans.add(new LogSpan(e.getKey(), from, until));
            }
        }
        return spans;
    }

    private static boolean selected(LogSelection selection, int partition, long offset) {
        return selection.ids() == null
                || selection.ids().stream().anyMatch(i -> i.partition() == partition && i.offset() == offset);
    }

    private static Long estimate(LogSelection selection, List<LogSpan> spans) {
        if (selection.ids() != null) {
            return (long) selection.ids().size();
        }
        return spans.stream().mapToLong(s -> s.until() - s.from()).sum();
    }

    private boolean exists(UUID clusterId, ResourceId topic) {
        try {
            extensions.require(clusterId, LogBounds.class).partitions(clusterId, topic);
            return true;
        } catch (NotFoundException _) {
            return false;
        }
    }

    private static Finding missing(ResourceId topic) {
        return new Finding(
                FindingKind.REFUSE,
                "target-missing",
                "The topic " + topic.name() + " does not exist on the target cluster. Rahdar does not create it.",
                null);
    }

    private static ResourceId parse(String text, String field) {
        try {
            return ResourceId.parse(text);
        } catch (RuntimeException _) {
            throw new IllegalArgumentException(field + " is not a topic id.");
        }
    }

    private void requireLog(UUID clusterId, ResourceId topic) {
        if (!kinds.partitioned(clusterId, topic.kind().value())) {
            throw new ConflictException(MessagesProblems.NOT_A_LOG, "That resource is not a partitioned log.");
        }
    }

    static ClusterRequirement read(UUID clusterId, ResourceId topic) {
        return new ClusterRequirement(
                clusterId, MessagePermissions.MESSAGE_READ, ResourceRef.destination(topic.name()));
    }

    static ClusterRequirement produce(UUID clusterId, ResourceId topic) {
        return new ClusterRequirement(
                clusterId, MessagePermissions.MESSAGE_PRODUCE, ResourceRef.destination(topic.name()));
    }

    private String hash(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- execute ----------------------------------------------------------------

    public LogTransferRunView execute(UUID clusterId, TransferRunEntity run, TransferExecuteRequest request) {
        return gatedExecute(executeParams(clusterId, run, request), run);
    }

    /** Everything {@link #execute} checks before it starts, and what the gate then holds. */
    TransferExecuteParams executeParams(UUID clusterId, TransferRunEntity run, TransferExecuteRequest request) {
        requirePermissions(run);
        requireClearSource(run);
        if (run.getState() != TransferState.PREVIEWED) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_RUN_STARTED,
                    "This transfer has already been started. Preview again to run it again.");
        }
        if (!run.getPlanHash().equals(request.planHash())) {
            throw new ConflictException(
                    CoreProblems.STALE_PREVIEW,
                    "This is not the plan that was previewed. Preview again and confirm what it shows.");
        }
        if (Instant.now().isAfter(run.getExpiresAt())) {
            throw new TransferRefusedException(
                    TransferProblems.TRANSFER_PREVIEW_EXPIRED,
                    "This preview expired at %s; the topics may have changed since. Preview again."
                            .formatted(run.getExpiresAt()));
        }
        List<Finding> findings = findings(run);
        List<String> refusals = findings.stream()
                .filter(f -> f.kind() == FindingKind.REFUSE)
                .map(Finding::words)
                .toList();
        if (!refusals.isEmpty()) {
            throw new TransferRefusedException(TransferProblems.TRANSFER_REFUSED, String.join(" ", refusals));
        }
        Set<String> acknowledged = request.acknowledged() == null ? Set.of() : Set.copyOf(request.acknowledged());
        List<String> unacknowledged = findings.stream()
                .filter(f -> f.kind() == FindingKind.WARN && !acknowledged.contains(f.code()))
                .map(Finding::code)
                .toList();
        if (!unacknowledged.isEmpty()) {
            throw new TransferRefusedException(
                    TransferProblems.TRANSFER_UNACKNOWLEDGED,
                    "Acknowledge every warning the preview raised before running it: "
                            + String.join(", ", unacknowledged) + ".");
        }
        long cap = settings.intValue(BrokerSettings.BULK_CAP);
        if (!request.override() && run.getEstimate() != null && run.getEstimate() > cap) {
            throw new BulkCapExceededException(run.getEstimate(), cap);
        }
        return new TransferExecuteParams(
                clusterId,
                run.getId(),
                run.getPlanHash(),
                run.getMode(),
                run.getSourceQueue(),
                run.getTargetClusterId(),
                run.getTargetQueue(),
                request.override(),
                request.acknowledged() == null ? List.of() : List.copyOf(request.acknowledged()),
                request.confirmSubscription());
    }

    @Gated("transfer.execute")
    private LogTransferRunView gatedExecute(TransferExecuteParams params, TransferRunEntity run) {
        try {
            return gate.run(Operation.of(params), () -> start(run));
        } catch (OperationHeldException e) {
            runs.extendPreview(run.getId(), e.expiresAt().plus(PREVIEW_LIFETIME));
            throw e;
        }
    }

    private LogTransferRunView start(TransferRunEntity preview) {
        requireClearSource(preview);
        Operator operator = handoff.capture();
        if (runs.claim(preview.getId(), Set.of(TransferState.PREVIEWED), TransferState.RUNNING, replicas.id()) == 0) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_RUN_STARTED, "This transfer has already been started.");
        }
        TransferRunEntity run = runs.findById(preview.getId()).orElseThrow();
        run.begin(
                TransferState.RUNNING,
                operator.actor().displayName(),
                operator.principal().userId(),
                replicas.id(),
                Instant.now());
        run = runs.save(run);
        runner.start(run.getId(), operator);
        return view(run);
    }

    /** The two permissions a run needs, on the clusters it is on, as the caller now holds them. */
    void requirePermissions(TransferRunEntity run) {
        LogPlan plan = plan(run);
        List<ClusterRequirement> needed = new ArrayList<>();
        needed.add(read(run.getSourceClusterId(), ResourceId.parse(plan.source())));
        plan.targets().forEach(t -> needed.add(produce(run.getTargetClusterId(), ResourceId.parse(t.topic()))));
        access.requireClusters(needed);
    }

    // ---- stop, resume, return, read ----------------------------------------------

    public LogTransferRunView stop(UUID clusterId, TransferRunEntity run) {
        requirePermissions(run);
        boolean here = runner.requestStop(run.getId());
        if (!here && !run.getState().active()) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_RUN_NOT_RUNNING,
                    "This transfer is not running, so there is nothing to stop.");
        }
        runs.requestStop(run.getId(), Instant.now());
        if (!here) {
            runner.signalStop(run.getId());
        }
        return view(runs.findById(run.getId()).orElseThrow());
    }

    public LogTransferRunView resume(UUID clusterId, TransferRunEntity run) {
        requirePermissions(run);
        requireClearSource(run);
        if (!run.getState().resumable()) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_RUN_NOT_RESUMABLE,
                    "Only a run that stopped, was interrupted or failed can be resumed.");
        }
        Operator operator = handoff.capture();
        String failure = run.failure();
        if (runs.claim(run.getId(), TransferState.RESUMABLE, TransferState.RUNNING, replicas.id()) == 0) {
            throw new ConflictException(TransferProblems.TRANSFER_RUN_NOT_RESUMABLE, "This run was already resumed.");
        }
        TransferRunEntity fresh = runs.findById(run.getId()).orElseThrow();
        fresh.begin(
                TransferState.RUNNING,
                operator.actor().displayName(),
                operator.principal().userId(),
                replicas.id(),
                Instant.now());
        fresh.resumedAfter(failure);
        fresh = runs.save(fresh);
        runner.start(fresh.getId(), operator);
        return view(fresh);
    }

    public LogTransferRunView view(TransferRunEntity run) {
        LogPlan plan = plan(run);
        List<Cursor> rows = cursors.of(run.getId());
        long inDoubt = rows.stream().mapToLong(Cursor::possiblyDuplicated).sum();
        boolean stale =
                run.getState() == TransferState.PREVIEWED && Instant.now().isAfter(run.getExpiresAt());
        return new LogTransferRunView(
                run.getId(),
                "LOG",
                plan.purpose(),
                run.getState(),
                new LogEnd(run.getSourceClusterId(), clusters.labelOf(run.getSourceClusterId()), plan.source()),
                new LogEnd(run.getTargetClusterId(), clusters.labelOf(run.getTargetClusterId()), plan.targetTopic()),
                plan.targets(),
                plan.unresolved(),
                plan.headersOnly() == null ? 0 : plan.headersOnly(),
                run.getEstimate(),
                run.getEstimateBytes(),
                plan.rule(),
                plan.ruleWords(),
                plan.spans(),
                run.getPlanHash(),
                run.getUsername(),
                run.getCreatedAt(),
                run.getExpiresAt(),
                run.getStartedAt(),
                run.getFinishedAt(),
                findings(run),
                cursors.progress(run.getId()),
                rows.stream().mapToLong(Cursor::copied).sum(),
                rows.stream().mapToLong(Cursor::missing).sum(),
                Math.max(run.getInDoubt(), inDoubt),
                run.getState().resumable(),
                false,
                RETURN_UNAVAILABLE,
                run.getAuditEventId(),
                run.getTargetAuditEventId(),
                run.getLastError(),
                stale);
    }

    /** A run is read by someone who may read its source topic and see its target cluster. */
    void requireReadable(TransferRunEntity run) {
        access.requireVisible(run.getTargetClusterId());
        access.requireClusters(List.of(
                read(run.getSourceClusterId(), ResourceId.parse(plan(run).source()))));
    }

    boolean mayRead(TransferRunEntity run) {
        try {
            requireReadable(run);
            return true;
        } catch (RuntimeException _) {
            return false;
        }
    }

    /** The gate's one-line summary of what a held log run would do. */
    public String summary(TransferRunEntity run) {
        LogPlan plan = plan(run);
        long count = run.getEstimate() == null ? 0 : run.getEstimate();
        String what = plan.purpose() == LogPurpose.REDRIVE ? "Re-drive" : "Copy";
        String to = plan.targetTopic() == null
                ? "the topics they came from"
                : "topic " + ResourceId.parse(plan.targetTopic()).name();
        return "Copy | %s %s from topic %s on %s to %s on %s"
                .formatted(
                        what,
                        run.getEstimate() == null ? "records" : count + " records",
                        ResourceId.parse(plan.source()).name(),
                        clusters.labelOf(run.getSourceClusterId()),
                        to,
                        targetLabel(run));
    }

    /**
     * The target cluster's name when it is the source, else a neutral phrase: the summary is saved once, in the
     * requester's context, and every approver reads it, so it never names a cluster the approver may not see.
     */
    private String targetLabel(TransferRunEntity run) {
        return run.getTargetClusterId().equals(run.getSourceClusterId())
                ? clusters.labelOf(run.getTargetClusterId())
                : ANOTHER_CLUSTER;
    }

    LogPlan plan(TransferRunEntity run) {
        return json.readValue(run.getSelection(), LogPlan.class);
    }

    List<Finding> findings(TransferRunEntity run) {
        return List.of(json.readValue(run.getFindings(), Finding[].class));
    }

    /** The key a log run's target is named by in {@link ResourceId} form, for a topic of the source's kind. */
    static ResourceId topicOf(ResourceId like, String name) {
        return new ResourceId(KindId.of(like.kind().value()), ResourcePath.of(name));
    }
}
