package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.operation.Operation.Seek;
import io.github.sudoitir.openbroker.operation.Operations;
import io.github.sudoitir.openbroker.operation.Precondition;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.WayBack;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.broker.ChangeInDoubtException;
import io.github.sudoitir.rahdar.system.kafka.KafkaOffsets.Plan;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedOperations.OffsetResetInput;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.OffsetRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.OffsetResult;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.OffsetRow;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Resets a group's offsets (ADR-0216): against the preview's state key, through the approval gate, audited with the
 * offsets before and after. The key is checked when asked and again when the operation runs, so a reset approved after
 * the group moved is refused as stale.
 */
@Service
@RequiredArgsConstructor
public class KafkaOffsetResets {

    /** An audit row keeps every partition's offset up to this many, and a summary per topic beyond it. */
    static final int SUMMARISE_ABOVE = 200;

    private static final String BEFORE = "before";

    /** The parameters of {@code subscription.seek}; the etag pins the state the operator confirmed. */
    public record OffsetResetParams(
            UUID clusterId,
            String group,
            List<String> topics,
            String to,
            String value,
            String etag,
            Map<String, Map<String, Long>> offsets) {}

    private final KafkaOffsets offsets;
    private final BrokerGateway gateway;
    private final OperationGate gate;
    private final AuditService audit;
    private final ActorResolver actors;
    private final WayBack wayBack;

    public OffsetResult reset(UUID clusterId, String group, OffsetRequest request) {
        Plan plan = offsets.plan(clusterId, group, request);
        KafkaEtags.require(request.etag(), plan.view().etag());
        refuseIfBlocked(plan);
        return gated(new OffsetResetParams(
                clusterId, group, request.topics(), request.to(), request.value(), request.etag(), request.offsets()));
    }

    /** What the gate pins: the state key now, and how many partitions the reset moves. */
    public Effect estimate(OffsetResetParams p) {
        Plan plan = offsets.plan(p.clusterId(), p.group(), request(p));
        long moving = plan.view().partitions().stream()
                .filter(r -> r.refused() == null)
                .count();
        return new Effect(moving, "partitions", plan.view().etag(), reach(plan));
    }

    /** What the group would skip and read twice from where it is now, which the target alone does not say. */
    private static String reach(Plan plan) {
        long skipped = 0;
        long reread = 0;
        long without = 0;
        for (OffsetRow row : plan.view().partitions()) {
            if (row.refused() == null) {
                skipped += row.skipped();
                reread += row.reread();
                without += row.current() == null ? 1 : 0;
            }
        }
        String reach = "Skips " + skipped + (skipped == 1 ? " record" : " records") + " and reads " + reread
                + (reread == 1 ? " record" : " records") + " again.";
        return without == 0
                ? reach
                : reach + " " + without + (without == 1 ? " partition has" : " partitions have")
                        + " no offset now, as after a topic was created again.";
    }

    @Gated("subscription.seek")
    private OffsetResult gated(OffsetResetParams p) {
        return gate.run(Operation.of(p), () -> run(p));
    }

    public void replay(OffsetResetParams p) {
        run(p);
    }

    private OffsetResult run(OffsetResetParams p) {
        Plan plan = offsets.plan(p.clusterId(), p.group(), request(p));
        KafkaEtags.require(p.etag(), plan.view().etag());
        refuseIfBlocked(plan);
        Map<String, Object> params = Map.of(
                "to",
                p.to(),
                "value",
                p.value() == null ? "" : p.value(),
                BEFORE,
                moves(plan, true),
                "planned",
                moves(plan, false));
        AuditEvent event = audit.begin(
                actors.resolve(), "RESET_GROUP_OFFSETS", "SUBSCRIPTION", p.group(), p.clusterId(), null, params, false);
        try {
            ClusterConnection connection = gateway.cluster(p.clusterId());
            List<String> moved = new ArrayList<>();
            List<String> pending = new ArrayList<>(plan.positions().keySet());
            for (Map.Entry<String, Position> topic : plan.positions().entrySet()) {
                OffsetResult stopped = seek(p, connection, plan, topic, event, moved, pending);
                if (stopped != null) {
                    return stopped;
                }
                moved.add(topic.getKey());
                pending.remove(topic.getKey());
            }
            long partitions = partitionsOf(plan, moved);
            audit.finish(
                    event, false, partitions, null, Map.of(BEFORE, moves(plan, true), "after", moves(plan, false)));
            offerWayBack(p, plan, moved);
            return new OffsetResult(
                    plan.view().partitions(), partitions, List.copyOf(moved), List.of(), List.of(), null);
        } catch (ChangeInDoubtException e) {
            audit.inDoubt(event, 0, e.getMessage(), Map.of(BEFORE, moves(plan, true), "after", moves(plan, false)));
            throw e;
        } catch (RuntimeException e) {
            audit.fail(event, e.getMessage());
            throw e;
        }
    }

    private OffsetResult seek(
            OffsetResetParams p,
            ClusterConnection connection,
            Plan plan,
            Map.Entry<String, Position> topic,
            AuditEvent event,
            List<String> moved,
            List<String> pending) {
        try {
            Operations operations = connection.operations();
            KafkaFailures.change(() -> operations
                    .execute(
                            plan.ids().get(topic.getKey()),
                            new Seek(topic.getValue()),
                            Scope.whole(),
                            Precondition.ifMatch(plan.etags().get(topic.getKey())))
                    .orThrow());
            return null;
        } catch (ChangeInDoubtException e) {
            if (plan.positions().size() == 1) {
                throw e;
            }
            if (!moved.isEmpty()) {
                offerWayBack(p, plan, moved);
            }
            pending.remove(topic.getKey());
            return partial(event, plan, moved, pending, List.of(topic.getKey()), e);
        } catch (RuntimeException e) {
            if (moved.isEmpty()) {
                throw e;
            }
            offerWayBack(p, plan, moved);
            return partial(event, plan, moved, pending, List.of(), e);
        }
    }

    /** Back to the offsets each moved partition had; one that had none stays where it is now. */
    private void offerWayBack(OffsetResetParams p, Plan plan, List<String> moved) {
        Map<String, Map<String, Long>> before = new TreeMap<>();
        int without = 0;
        for (OffsetRow row : plan.view().partitions()) {
            if (row.refused() != null || !moved.contains(row.topic())) {
                continue;
            }
            if (row.current() == null) {
                without++;
            } else {
                before.computeIfAbsent(row.topic(), topic -> new TreeMap<>())
                        .put(String.valueOf(row.partition()), row.current());
            }
        }
        String note = without == 0
                ? null
                : (without == 1 ? "1 partition" : without + " partitions")
                        + " had no offset before, and a reset cannot take one away.";
        wayBack.offer(
                "subscription.seek",
                before.isEmpty() ? null : new OffsetResetInput(p.clusterId(), p.group(), null, "offsets", null, before),
                note);
    }

    /**
     * A reset that stopped after some topics moved: those stay moved, so the audit row records what moved and what did
     * not, as a failure, and the answer names both with the cause instead of hiding the topics that did move. A topic the
     * cluster did not confirm is named apart and leaves the row in doubt.
     */
    private OffsetResult partial(
            AuditEvent event,
            Plan plan,
            List<String> moved,
            List<String> pending,
            List<String> unconfirmed,
            RuntimeException cause) {
        String why = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
        long partitions = partitionsOf(plan, moved);
        // What may have moved is recorded too, so that it can be checked and put back by hand.
        List<String> touched = new ArrayList<>(moved);
        touched.addAll(unconfirmed);
        Map<String, Object> detail = Map.of(
                "movedTopics",
                List.copyOf(moved),
                "notMovedTopics",
                List.copyOf(pending),
                "unconfirmedTopics",
                unconfirmed,
                BEFORE,
                moves(plan, true, touched),
                "after",
                moves(plan, false, touched));
        if (unconfirmed.isEmpty()) {
            audit.finish(event, true, partitions, why, detail);
        } else {
            audit.inDoubt(event, partitions, why, detail);
        }
        return new OffsetResult(
                plan.view().partitions(), partitions, List.copyOf(moved), List.copyOf(pending), unconfirmed, why);
    }

    private static long partitionsOf(Plan plan, List<String> topics) {
        return plan.view().partitions().stream()
                .filter(r -> r.refused() == null && topics.contains(r.topic()))
                .count();
    }

    static void refuseIfBlocked(Plan plan) {
        if (plan.view().blocked() != null) {
            throw new ConflictException(BrokerProblems.NOT_EMPTY, plan.view().blocked());
        }
        List<String> refused = plan.view().partitions().stream()
                .map(OffsetRow::refused)
                .filter(r -> r != null)
                .toList();
        if (!refused.isEmpty()) {
            throw new IllegalArgumentException(String.join(" ", refused));
        }
    }

    /** "topic/partition" to offset, as they are (before) or will be (after), for the audit row. */
    private static Object moves(Plan plan, boolean before) {
        return recorded(offsets(plan, before, null));
    }

    /** The same, for the named topics only. */
    private static Object moves(Plan plan, boolean before, List<String> topics) {
        return recorded(offsets(plan, before, topics));
    }

    /**
     * The offsets as the audit row keeps them: every partition up to {@link #SUMMARISE_ABOVE}, and above that a count and
     * the lowest and highest offset per topic, marked {@code summarised}, so a row stays small at thousands of
     * partitions. The row's {@code to} and {@code value} still say where the reset aimed.
     */
    static Object recorded(Map<String, Long> offsets) {
        if (offsets.size() <= SUMMARISE_ABOVE) {
            return offsets;
        }
        Map<String, long[]> stats = new TreeMap<>();
        offsets.forEach((key, offset) -> {
            long[] t = stats.computeIfAbsent(
                    key.substring(0, key.lastIndexOf('/')), topic -> new long[] {0, Long.MAX_VALUE, Long.MIN_VALUE});
            t[0]++;
            t[1] = Math.min(t[1], offset);
            t[2] = Math.max(t[2], offset);
        });
        Map<String, Object> perTopic = new TreeMap<>();
        stats.forEach((topic, t) -> perTopic.put(topic, Map.of("partitions", t[0], "min", t[1], "max", t[2])));
        return Map.of("summarised", true, "topics", perTopic);
    }

    private static Map<String, Long> offsets(Plan plan, boolean before, List<String> topics) {
        Map<String, Long> out = new TreeMap<>();
        for (OffsetRow r : plan.view().partitions()) {
            if (topics != null && !topics.contains(r.topic())) {
                continue;
            }
            Long value = before ? r.current() : r.next();
            if (value != null) {
                out.put(r.topic() + "/" + r.partition(), value);
            }
        }
        return out;
    }

    private static OffsetRequest request(OffsetResetParams p) {
        return new OffsetRequest(p.topics(), p.to(), p.value(), p.etag(), p.offsets());
    }
}
