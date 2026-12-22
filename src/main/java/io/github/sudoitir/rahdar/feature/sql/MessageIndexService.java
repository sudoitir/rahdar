package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.MessagePermissions;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageCaptureNodeEntity;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageCaptureNodeRepository;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageIndexSubscriptionEntity;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.MessageIndexSubscriptionRepository;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleRegistry;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.SettingsPermissions;
import io.github.sudoitir.rahdar.kernel.settings.RahdarInstance;
import io.github.sudoitir.rahdar.platform.broker.RahdarNames;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Index subscriptions: the deliberate act of storing message payload (ADR-0059).
 *
 * <p>Creating one is a configuration change, not a query, so it takes the settings
 * write permission, passes the approval gate and is audited — including what it will keep and for how long.
 * Deleting one destroys everything it captured, so the count that will be destroyed
 * is available before the deletion is armed, and the deletion reports what it
 * actually removed.
 */
@Service
@RequiredArgsConstructor
public class MessageIndexService {

    private final MessageIndexSubscriptionRepository subscriptions;
    private final QueueSnapshots snapshots;
    private final MessageIndexCapture capture;
    private final MessageCaptureNodeRepository captureNodes;
    private final ClusterDirectory nodes;
    private final ClusterAccessGuard clusterAccess;
    private final ActorResolver actorResolver;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final CaptureAddresses captureAddresses;
    private final CaptureConsumer consumers;
    private final CaptureReconciler reconciler;
    private final CaptureTap tap;
    private final CaptureProperties captureProperties;
    private final RahdarInstance instance;
    private final LifecycleRegistry lifecycle;
    private final ClusterKinds kinds;
    private final OperationGate gate;
    private final AuditedChange changes;

    /** What creating a capture subscription would do on the broker, resolved without changing anything. */
    public record Preview(
            List<String> destinations,
            List<String> nodes,
            long ringMessages,
            long ringBytes,
            List<String> brokerObjects,
            String brokerXml,
            String refusal) {}

    /**
     * The dry run of {@link #create} for a capture subscription (message-capture spec): the same
     * permission and the same validation, then what it resolves to — destinations, target nodes,
     * bounds and broker objects — with nothing saved and no broker contacted.
     */
    @Transactional(readOnly = true)
    public Preview preview(UUID clusterId, Spec spec) {
        String pattern = validPattern(spec.subscriptionPattern());
        clusterAccess.requireOnAll(clusterId, ResourceType.SUBSCRIPTION, pattern, SqlPermissions.CAPTURE_WRITE);
        MessageIndexSubscriptionEntity draft = new MessageIndexSubscriptionEntity();
        draft.setId(Ids.v7());
        draft.setClusterId(clusterId);
        draft.setSubscriptionPattern(pattern);
        draft.setMode(CaptureMode.CAPTURE);
        if (spec.retentionDays() != null) {
            draft.setRetentionDays(validRetention(spec.retentionDays()));
        }
        applyBounds(draft, spec);

        List<String> addresses = List.copyOf(captureAddresses.of(clusterId, draft));
        List<String> nodeNames = reconciler.servingNodes(clusterId).stream()
                .map(ClusterNode::getName)
                .toList();
        List<String> objects = new ArrayList<>();
        for (String address : addresses) {
            String name = CaptureNames.of(instance.id(), address, draft.getId());
            objects.addAll(tap.previewObjects(clusterId, name, address, draft.getRingSize()));
        }
        if (!addresses.isEmpty()) {
            objects.addAll(tap.previewSharedObjects(clusterId, CaptureNames.matchFor(instance.id())));
        }
        String refusal = refusal(addresses, draft);
        return new Preview(
                addresses,
                nodeNames,
                draft.getRingSize(),
                captureProperties.maxRingBytes().toBytes(),
                List.copyOf(objects),
                tap.captureBrokerXml(clusterId, instance.id(), draft.getRingSize()),
                refusal);
    }

    /**
     * What a subscription is currently costing.
     *
     * @param messages rows the index holds for this subscription's queues
     * @param payloadBytes the bodies and properties held, which is the part an
     *     operator is deciding about; the table's own overhead is not included
     */
    public record Footprint(long messages, long payloadBytes, Instant oldest) {}

    /**
     * @param notCapturing why this subscription is recording nothing, or {@code null}
     *     when it is running. An empty index and a broken subscription look identical
     *     from a query, so the reason travels with the subscription rather than being
     *     left in a log.
     * @param backlogInProgress whether a sampled subscription is still indexing the messages
     *     that were already on its queues, so its index is not yet up to date
     */
    public record Subscription(
            MessageIndexSubscriptionEntity entity,
            Footprint footprint,
            String notCapturing,
            boolean backlogInProgress,
            List<CaptureNode> nodes) {}

    /** Per-node capture state with the node's name resolved, which the state row does not carry. */
    public record CaptureNode(MessageCaptureNodeEntity state, String nodeName) {}

    private Subscription describe(MessageIndexSubscriptionEntity entity, Footprint footprint) {
        // A sampled subscription has no per-node capture state, and reporting an empty
        // list for it is the honest answer rather than a missing one.
        List<CaptureNode> captureState = entity.getMode() == CaptureMode.CAPTURE
                ? captureNodes.findBySubscriptionId(entity.getId()).stream()
                        .map(state -> new CaptureNode(
                                state,
                                nodes.node(state.getNodeId())
                                        .map(ClusterNode::getName)
                                        .orElse(null)))
                        .toList()
                : List.of();
        return new Subscription(
                entity,
                footprint,
                capture.notCapturingReason(entity.getId()).orElse(null),
                entity.getMode() != CaptureMode.CAPTURE && capture.backlogInProgress(entity.getId()),
                captureState);
    }

    /** The bounds and mode a subscription is created or changed with. Null means "leave it". */
    public record Spec(
            String subscriptionPattern,
            Long intervalMs,
            Integer retentionDays,
            Boolean enabled,
            CaptureMode mode,
            Long ringSize,
            String filterString,
            Long maxBytes,
            Integer maxRate,
            Integer bodyCapBytes) {}

    @Transactional(readOnly = true)
    public List<Subscription> list(UUID clusterId) {
        clusterAccess.requireVisible(clusterId);
        return subscriptions.findByClusterId(clusterId).stream()
                .filter(s -> readable(clusterId, s))
                .map(s -> describe(s, footprint(s)))
                .toList();
    }

    /**
     * What an index subscription says, as a change to it reads and pins it.
     *
     * @param mode {@code SAMPLE} reads what is on a queue now and then; {@code CAPTURE} copies everything sent
     */
    record Indexing(
            CaptureMode mode,
            boolean enabled,
            long intervalMs,
            int retentionDays,
            long ringSize,
            String filterString,
            long maxBytes,
            int maxRate,
            int bodyCapBytes) {

        static Indexing of(MessageIndexSubscriptionEntity e) {
            return new Indexing(
                    e.getMode(),
                    e.isEnabled(),
                    e.getIntervalMs(),
                    e.getRetentionDays(),
                    e.getRingSize(),
                    e.getFilterString(),
                    e.getMaxBytes(),
                    e.getMaxRate(),
                    e.getBodyCapBytes());
        }

        void applyTo(MessageIndexSubscriptionEntity e) {
            e.setMode(mode);
            e.setEnabled(enabled);
            e.setIntervalMs(intervalMs);
            e.setRetentionDays(retentionDays);
            e.setRingSize(ringSize);
            e.setFilterString(filterString);
            e.setMaxBytes(maxBytes);
            e.setMaxRate(maxRate);
            e.setBodyCapBytes(bodyCapBytes);
        }

        boolean captures() {
            return enabled && mode == CaptureMode.CAPTURE;
        }

        /** Every bound that sets what a subscription copies and keeps. */
        Map<String, Object> bounds() {
            Map<String, Object> bounds = new LinkedHashMap<>();
            bounds.put("ringSize", ringSize);
            bounds.put("maxBytes", maxBytes);
            bounds.put("maxRate", maxRate);
            bounds.put("bodyCapBytes", bodyCapBytes);
            bounds.put("filterString", String.valueOf(filterString));
            return bounds;
        }
    }

    /** What the gate holds of storing the messages of the queues a pattern names. */
    record IndexCreateParams(UUID clusterId, String pattern, Indexing after) {}

    /** What the gate holds of changing how they are stored, and for how long. */
    record IndexUpdateParams(UUID clusterId, UUID subscriptionId, String pattern, Indexing before, Indexing after) {

        /** Whether fewer messages, or less of each, are recorded from now on, or stored ones are removed sooner. */
        boolean losesMessages() {
            boolean stops = before.enabled() && !after.enabled();
            boolean samplesOnly = before.captures() && after.mode() != CaptureMode.CAPTURE;
            boolean narrows =
                    after.filterString() != null && !after.filterString().equals(before.filterString());
            boolean lowers = after.ringSize() < before.ringSize()
                    || after.maxBytes() < before.maxBytes()
                    || after.maxRate() < before.maxRate()
                    || after.bodyCapBytes() < before.bodyCapBytes();
            boolean readsLessOften = before.mode() == CaptureMode.SAMPLE
                    && after.mode() == CaptureMode.SAMPLE
                    && after.intervalMs() > before.intervalMs();
            return stops
                    || samplesOnly
                    || readsLessOften
                    || narrows
                    || lowers
                    || after.retentionDays() < before.retentionDays();
        }
    }

    /** What the gate holds of no longer storing them and deleting those stored. */
    record IndexDeleteParams(UUID clusterId, UUID subscriptionId, String pattern, Indexing before) {}

    public Subscription create(UUID clusterId, Spec spec) {
        return gatedCreate(planCreate(clusterId, spec));
    }

    public Subscription update(UUID clusterId, UUID id, Spec spec) {
        return gatedUpdate(planUpdate(clusterId, id, spec));
    }

    /** What a deletion destroyed, and whether it left broker objects to be swept. */
    public record Deleted(long messagesDestroyed, boolean hadCapture) {}

    /** Deletes the subscription and every message it captured. Returns how many were destroyed. */
    public Deleted delete(UUID clusterId, UUID id) {
        return gatedDelete(planDelete(clusterId, id));
    }

    /** What {@link #create} would change, once the caller is known to be allowed to store what the pattern names. */
    IndexCreateParams planCreate(UUID clusterId, Spec spec) {
        CaptureMode mode = spec.mode() == null ? CaptureMode.SAMPLE : spec.mode();
        String pattern = validPattern(spec.subscriptionPattern());
        requireMayChange(clusterId, mode, pattern);

        MessageIndexSubscriptionEntity draft = draft(clusterId, pattern);
        draft.setIntervalMs(spec.intervalMs() == null ? 5000L : validInterval(spec.intervalMs()));
        draft.setRetentionDays(
                spec.retentionDays() == null
                        ? Math.min(7, storeRetentionDays())
                        : validRetention(spec.retentionDays()));
        draft.setEnabled(true);
        draft.setMode(mode);
        applyBounds(draft, spec);
        return new IndexCreateParams(clusterId, pattern, Indexing.of(draft));
    }

    /** What {@link #update} would change, once the caller is known to be allowed to make it. */
    IndexUpdateParams planUpdate(UUID clusterId, UUID id, Spec spec) {
        MessageIndexSubscriptionEntity entity = seenByCaller(clusterId, id);
        Indexing before = Indexing.of(entity);
        CaptureMode target = spec.mode() == null ? before.mode() : spec.mode();
        requireMayUpdate(clusterId, entity.getSubscriptionPattern(), before.mode(), target);

        MessageIndexSubscriptionEntity draft = draft(clusterId, entity.getSubscriptionPattern());
        before.applyTo(draft);
        draft.setMode(target);
        if (spec.enabled() != null) {
            draft.setEnabled(spec.enabled());
        }
        if (spec.intervalMs() != null) {
            draft.setIntervalMs(validInterval(spec.intervalMs()));
        }
        if (spec.retentionDays() != null) {
            draft.setRetentionDays(validRetention(spec.retentionDays()));
        }
        applyBounds(draft, spec);
        return new IndexUpdateParams(clusterId, id, entity.getSubscriptionPattern(), before, Indexing.of(draft));
    }

    /** What {@link #delete} would change, once the caller is known to be allowed to make it. */
    IndexDeleteParams planDelete(UUID clusterId, UUID id) {
        MessageIndexSubscriptionEntity entity = seenByCaller(clusterId, id);
        requireMayChange(clusterId, entity.getMode(), entity.getSubscriptionPattern());
        return new IndexDeleteParams(clusterId, id, entity.getSubscriptionPattern(), Indexing.of(entity));
    }

    // ---- for the gate ---------------------------------------------------

    /** How many queues or addresses it would store the messages of now, as a caller who may. */
    int matchesNow(IndexCreateParams p) {
        requireMayChange(p.clusterId(), p.after().mode(), p.pattern());
        return queuesOf(draftOf(p)).size();
    }

    /** Why a capture would record nothing as things are, or null. */
    String refusalNow(IndexCreateParams p) {
        if (p.after().mode() != CaptureMode.CAPTURE) {
            return null;
        }
        MessageIndexSubscriptionEntity draft = draftOf(p);
        List<String> addresses = List.copyOf(captureAddresses.of(p.clusterId(), draft));
        return addresses.isEmpty()
                ? "The pattern matches no address, so nothing is captured."
                : refusal(addresses, draft);
    }

    /** What the subscription says and holds now, as a caller who may change it. */
    record Standing(String state, long messages) {}

    Standing standing(IndexUpdateParams p) {
        MessageIndexSubscriptionEntity entity = seenByCaller(p.clusterId(), p.subscriptionId());
        requireMayUpdate(
                p.clusterId(),
                entity.getSubscriptionPattern(),
                entity.getMode(),
                p.after().mode());
        return new Standing(
                SeenState.key(Indexing.of(entity)), footprint(entity).messages());
    }

    Standing standing(IndexDeleteParams p) {
        MessageIndexSubscriptionEntity entity = seenByCaller(p.clusterId(), p.subscriptionId());
        requireMayChange(p.clusterId(), entity.getMode(), entity.getSubscriptionPattern());
        return new Standing(
                SeenState.key(Indexing.of(entity)), footprint(entity).messages());
    }

    /** Runs an approved change as its requester. */
    void replay(IndexCreateParams p) {
        requireMayChange(p.clusterId(), p.after().mode(), p.pattern());
        gatedCreate(p);
    }

    /** Runs an approved change as its requester. */
    void replay(IndexUpdateParams p) {
        seenByCaller(p.clusterId(), p.subscriptionId());
        requireMayUpdate(
                p.clusterId(), p.pattern(), p.before().mode(), p.after().mode());
        gatedUpdate(p);
    }

    /** Runs an approved change as its requester. */
    void replay(IndexDeleteParams p) {
        seenByCaller(p.clusterId(), p.subscriptionId());
        requireMayChange(p.clusterId(), p.before().mode(), p.pattern());
        gatedDelete(p);
    }

    // ---- the changes ----------------------------------------------------

    @Gated("message-index.create")
    private Subscription gatedCreate(IndexCreateParams p) {
        return gate.run(Operation.of(p), () -> {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("subscriptionPattern", p.pattern());
            params.put("mode", p.after().mode().name());
            params.put(INTERVAL_MS, p.after().intervalMs());
            params.put(RETENTION_DAYS, p.after().retentionDays());
            params.put("storesMessageBodies", true);
            // What sets exposure is exactly what gets audited: every bound the capture runs under.
            params.putAll(p.after().bounds());
            AuditEvent event = begin("sql.index.create", p.clusterId(), p.pattern(), params);
            MessageIndexSubscriptionEntity saved = changes.run(event, () -> {
                validRetention(p.after().retentionDays());
                MessageIndexSubscriptionEntity entity = draftOf(p);
                entity.setCaptureFrom(Instant.now());
                entity.setCreatedAt(Instant.now());
                entity.setCreatedBy(actorName());
                return subscriptions.save(entity);
            });
            converge(saved);
            return describe(saved, new Footprint(0, 0, null));
        });
    }

    @Gated("message-index.update")
    private Subscription gatedUpdate(IndexUpdateParams p) {
        return gate.run(Operation.of(p), () -> {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("enabled", String.valueOf(p.after().enabled()));
            params.put("mode", String.valueOf(p.after().mode()));
            params.put(INTERVAL_MS, String.valueOf(p.after().intervalMs()));
            params.put(RETENTION_DAYS, String.valueOf(p.after().retentionDays()));
            p.before().bounds().forEach((k, v) -> params.put(k + "Before", String.valueOf(v)));
            AuditEvent event = begin("sql.index.update", p.clusterId(), p.pattern(), params);
            MessageIndexSubscriptionEntity saved = changes.run(event, () -> {
                if (p.after().retentionDays() != p.before().retentionDays()) {
                    validRetention(p.after().retentionDays());
                }
                MessageIndexSubscriptionEntity entity = unchanged(p.clusterId(), p.subscriptionId(), p.before());
                p.after().applyTo(entity);
                return subscriptions.save(entity);
            });
            follow(p, saved);
            return describe(saved, footprint(saved));
        });
    }

    /** Makes the running capture match a change that has committed. It calls brokers, so never inside a transaction. */
    private void follow(IndexUpdateParams p, MessageIndexSubscriptionEntity saved) {
        UUID id = p.subscriptionId();
        // A disabled subscription stops recording at once rather than at the next
        // reconcile: an operator who turns capture off has usually just decided
        // that this payload should not be stored.
        capture.stop(id);
        boolean captured = p.before().mode() == CaptureMode.CAPTURE;
        boolean stillCapturing = p.after().captures();
        if (captured && (!stillCapturing || !p.before().enabled())) {
            consumers.stopSubscription(id);
        }
        if (captured && !stillCapturing) {
            // With the drain stopped, the divert would keep copying into a capture queue
            // nothing empties until the next scheduled pass. Remove it now, the way a
            // deletion does. A pass already holding the cluster's lock skips this sweep,
            // and the pass after it removes the divert.
            reconciler.reconcileNow(p.clusterId());
        }
        if (stillCapturing && !p.after().bounds().equals(p.before().bounds())) {
            // The tap on the broker still carries the old filter and bounds, and a divert is
            // never changed in place: re-create it.
            reconciler.reinstall(p.clusterId(), id);
        }
        converge(saved);
    }

    @Gated("message-index.delete")
    private Deleted gatedDelete(IndexDeleteParams p) {
        return gate.run(Operation.of(p), () -> {
            long held = footprint(require(p.clusterId(), p.subscriptionId())).messages();
            AuditEvent event = begin(
                    "sql.index.delete",
                    p.clusterId(),
                    p.pattern(),
                    Map.of("subscriptionPattern", p.pattern(), "capturedMessages", held));
            boolean hadCapture = p.before().mode() == CaptureMode.CAPTURE;
            long destroyed = changes.run(
                    event,
                    () -> {
                        MessageIndexSubscriptionEntity entity =
                                unchanged(p.clusterId(), p.subscriptionId(), p.before());
                        // Recording stops before any row is deleted, so nothing captured after the operator's
                        // decision survives it (message-capture spec).
                        capture.stop(p.subscriptionId());
                        consumers.stopSubscription(p.subscriptionId());
                        long rows = deleteCaptured(entity);
                        subscriptions.delete(entity);
                        return rows;
                    },
                    Long::longValue);
            if (hadCapture) {
                // The taps this subscription owned are now orphans. The reconciler is the only
                // thing that removes one (ADR-0062 D4), under the cluster lock, once the
                // transaction that deleted the rows has committed.
                reconciler.reconcileNow(p.clusterId());
            }
            return new Deleted(destroyed, hadCapture);
        });
    }

    private AuditEvent begin(String action, UUID clusterId, String pattern, Map<String, ?> params) {
        return audit.begin(actorResolver.resolve(), action, CLUSTER, pattern, clusterId, null, params, false);
    }

    /** The subscription, unless it is no longer the one the change was asked for. */
    private MessageIndexSubscriptionEntity unchanged(UUID clusterId, UUID id, Indexing before) {
        MessageIndexSubscriptionEntity entity = subscriptions
                .findWithLockById(id)
                .filter(s -> s.getClusterId().equals(clusterId))
                .orElseThrow(() -> new NotFoundException("Index subscription", id));
        SeenState.requireSame(before, Indexing.of(entity));
        return entity;
    }

    private static MessageIndexSubscriptionEntity draft(UUID clusterId, String pattern) {
        MessageIndexSubscriptionEntity draft = new MessageIndexSubscriptionEntity();
        draft.setId(Ids.v7());
        draft.setClusterId(clusterId);
        draft.setSubscriptionPattern(pattern);
        return draft;
    }

    private static MessageIndexSubscriptionEntity draftOf(IndexCreateParams p) {
        MessageIndexSubscriptionEntity draft = draft(p.clusterId(), p.pattern());
        p.after().applyTo(draft);
        return draft;
    }

    // ---- internals ------------------------------------------------------

    /**
     * A capture records the messages of every queue its pattern can match, so it is changed only by a caller
     * who holds {@code capture:write} on all of them. A sample is a cluster-level setting.
     */
    private void requireMayChange(UUID clusterId, CaptureMode mode, String pattern) {
        if (mode == CaptureMode.CAPTURE) {
            clusterAccess.requireOnAll(clusterId, ResourceType.SUBSCRIPTION, pattern, SqlPermissions.CAPTURE_WRITE);
        } else {
            clusterAccess.requireCluster(clusterId, SettingsPermissions.SETTINGS_WRITE);
        }
    }

    /**
     * Gated on what the subscription will be as well as what it is: turning capture on is the act that needs the
     * authority, and turning it off needs it too — stopping capture stops recording payload someone is relying on.
     */
    private void requireMayUpdate(UUID clusterId, String pattern, CaptureMode before, CaptureMode after) {
        requireMayChange(
                clusterId,
                before == CaptureMode.CAPTURE || after == CaptureMode.CAPTURE
                        ? CaptureMode.CAPTURE
                        : CaptureMode.SAMPLE,
                pattern);
    }

    /** The subscription, when the caller may read what it indexes: otherwise it is not there for them. */
    private MessageIndexSubscriptionEntity seenByCaller(UUID clusterId, UUID id) {
        MessageIndexSubscriptionEntity entity = require(clusterId, id);
        if (!readable(clusterId, entity)) {
            throw new NotFoundException("Index subscription", id);
        }
        return entity;
    }

    /** A subscription is seen by a caller who may read every message it indexes. */
    private boolean readable(UUID clusterId, MessageIndexSubscriptionEntity subscription) {
        return clusterAccess.mayOnAll(
                clusterId,
                ResourceType.SUBSCRIPTION,
                subscription.getSubscriptionPattern(),
                MessagePermissions.MESSAGE_READ);
    }

    /** The largest capture queue, in messages (ADR-0079). The byte bound on the broker is the other half. */
    static final long MAX_RING_SIZE = 1_000_000L;

    private static final String INTERVAL_MS = "intervalMs";
    private static final String RETENTION_DAYS = "retentionDays";
    private static final String CLUSTER = "CLUSTER";

    /** Why a capture cannot start, or null when nothing stands in its way. */
    private String refusal(List<String> addresses, MessageIndexSubscriptionEntity draft) {
        if (addresses.isEmpty()) {
            return "The pattern '" + draft.getSubscriptionPattern()
                    + "' matches no address on this cluster, so nothing would" + " be captured.";
        }
        String role = captureProperties.brokerRole();
        if (role == null || role.isBlank()) {
            return "Capture needs rahdar.capture.broker-role (RAHDAR_CAPTURE_BROKER_ROLE) set to"
                    + " the broker role Rahdar's own user holds.";
        }
        return null;
    }

    /**
     * Bounds outside their range are refused, naming the field and the range, never adjusted.
     * A value silently changed into range is a value the operator did not choose, applied to
     * how much production payload is copied and stored (operator-ui spec). An unset bound keeps
     * whatever the entity already carries, which for a new subscription is the field's own
     * default — the defaults live on the entity so that a subscription created any other way is
     * bounded too.
     */
    private static void applyBounds(MessageIndexSubscriptionEntity entity, Spec spec) {
        if (spec.ringSize() != null) {
            entity.setRingSize(inRange("ringSize", spec.ringSize(), 100L, MAX_RING_SIZE));
        }
        if (spec.maxBytes() != null) {
            entity.setMaxBytes(inRange("maxBytes", spec.maxBytes(), 1L, Long.MAX_VALUE));
        }
        if (spec.maxRate() != null) {
            entity.setMaxRate((int) inRange("maxRate", spec.maxRate(), 1, 1_000_000));
        }
        if (spec.bodyCapBytes() != null) {
            entity.setBodyCapBytes((int) inRange("bodyCapBytes", spec.bodyCapBytes(), 1024, 16L * 1024 * 1024));
        }
        if (spec.filterString() != null) {
            if (spec.filterString().length() > 4096) {
                throw new IllegalArgumentException("filterString is longer than 4096 characters.");
            }
            entity.setFilterString(spec.filterString().isBlank() ? null : spec.filterString());
        }
    }

    private static long validInterval(long intervalMs) {
        return inRange(INTERVAL_MS, intervalMs, 1000, 3_600_000);
    }

    /** The message-index store's retention in whole days: the most any subscription may keep (ADR-0134). */
    private int storeRetentionDays() {
        return (int) lifecycle.retention(MessageIndexStore.ID).orElseThrow().toDays();
    }

    private int validRetention(int retentionDays) {
        int max = storeRetentionDays();
        if (retentionDays < 1 || retentionDays > max) {
            throw new IllegalArgumentException("retentionDays must be between 1 and " + max
                    + ", the message index's retention; got " + retentionDays + ".");
        }
        return retentionDays;
    }

    private static long inRange(String field, long value, long min, long max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(
                    field + " must be between " + min + " and " + max + "; got " + value + ".");
        }
        return value;
    }

    /**
     * Make the world match the subscription that was just written.
     *
     * <p>Only the sampled path converges inline. A capture pass makes management calls
     * to every live node, which a request does not wait for. The reconciler runs on its own
     * schedule and is idempotent, so the tap is installed on the next pass; the screen
     * says exactly that rather than implying it already happened. Removal usually does not
     * wait for it: turning capture off or deleting it sweeps once the change has committed,
     * unless a pass holds the cluster's lock at that moment, and then the next pass removes it.
     */
    private void converge(MessageIndexSubscriptionEntity entity) {
        if (entity.getMode() != CaptureMode.CAPTURE) {
            capture.reconcileSampling();
        }
    }

    private MessageIndexSubscriptionEntity require(UUID clusterId, UUID id) {
        return subscriptions
                .findById(id)
                .filter(s -> s.getClusterId().equals(clusterId))
                .orElseThrow(() -> new NotFoundException("Index subscription", id));
    }

    /**
     * The names this subscription's rows are stored under. Rows are keyed by name rather than
     * by subscription id, because a message two subscriptions match is one message, not two.
     * A sampled row carries the queue it was seen on; a captured row carries the address it was
     * routed to, which is not the queue name for a multicast address or a queue named
     * differently from its address.
     */
    private List<String> queuesOf(MessageIndexSubscriptionEntity subscription) {
        if (subscription.getMode() == CaptureMode.CAPTURE) {
            return List.copyOf(captureAddresses.of(subscription.getClusterId(), subscription));
        }
        String system = kinds.systemId(subscription.getClusterId());
        return snapshots.forCluster(subscription.getClusterId()).stream()
                .map(QueueSnapshot::queueName)
                .distinct()
                .filter(q -> QueueNamePattern.matches(system, subscription.getSubscriptionPattern(), q))
                .toList();
    }

    private Footprint footprint(MessageIndexSubscriptionEntity subscription) {
        List<String> queues = queuesOf(subscription);
        if (queues.isEmpty()) {
            return new Footprint(0, 0, null);
        }
        List<Object> binds = new ArrayList<>();
        binds.add(subscription.getClusterId());
        binds.addAll(queues);
        String placeholders = String.join(", ", Collections.nCopies(queues.size(), "?"));
        return jdbc.queryForObject(
                """
                SELECT count(*) AS messages,
                       coalesce(sum(coalesce(octet_length(body), 0) + pg_column_size(props)), 0) AS payload_bytes,
                       min(observed_at) AS oldest
                  FROM message_index
                 WHERE cluster_id = ? AND subscription IN (%s)
                """.formatted(placeholders),
                (rs, rowNum) -> new Footprint(
                        rs.getLong("messages"),
                        rs.getLong("payload_bytes"),
                        rs.getTimestamp("oldest") == null
                                ? null
                                : rs.getTimestamp("oldest").toInstant()),
                binds.toArray());
    }

    private long deleteCaptured(MessageIndexSubscriptionEntity subscription) {
        List<String> queues = queuesOf(subscription);
        if (queues.isEmpty()) {
            return 0;
        }
        // Everything the subscription could have captured, back to the start of its
        // retention window — bounded so the statement cannot run away on a partition
        // that a longer-lived subscription still owns.
        Instant floor = Instant.now().minus(Duration.ofDays(subscription.getRetentionDays() + 1L));
        List<Object> binds = new ArrayList<>();
        binds.add(subscription.getClusterId());
        binds.add(Timestamp.from(floor));
        binds.addAll(queues);
        String placeholders = String.join(", ", Collections.nCopies(queues.size(), "?"));
        return jdbc.update(
                "DELETE FROM message_index WHERE cluster_id = ? AND observed_at >= ? AND subscription IN ("
                        + placeholders + ')',
                binds.toArray());
    }

    /**
     * The pattern goes into a quoted SQL identifier when capture plans its query, so a
     * quote in it would be a second place where operator text becomes SQL text. There
     * is no legal Artemis queue name containing one.
     */
    private String validPattern(String pattern) {
        String trimmed = pattern == null ? "" : pattern.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("A subscription needs a queue name or pattern.");
        }
        if (trimmed.indexOf('"') >= 0 || trimmed.indexOf('\'') >= 0) {
            throw new IllegalArgumentException("A queue pattern cannot contain a quote character.");
        }
        if (trimmed.length() > 1000) {
            throw new IllegalArgumentException("A queue pattern is longer than 1000 characters.");
        }
        if (CaptureAddresses.isCaptureObject(trimmed)) {
            // Rahdar's own capture queues are never captured: doing so taps the taps (ADR-0079).
            throw new IllegalArgumentException("A pattern under "
                    + RahdarNames.CAPTURE_PREFIX + " or "
                    + RahdarNames.PLUGIN_TAP_PREFIX
                    + " names Rahdar's own capture or plugin tap objects, which cannot be captured.");
        }
        return trimmed;
    }

    private String actorName() {
        var actor = actorResolver.resolve();
        return actor == null ? null : actor.displayName();
    }
}
