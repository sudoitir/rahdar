package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.AlertCondition.Evaluation;
import io.github.sudoitir.rahdar.feature.alerting.AlertStateMachine.Transition;
import io.github.sudoitir.rahdar.feature.alerting.AlertStateMachine.TransitionKind;
import io.github.sudoitir.rahdar.feature.alerting.MaintenanceWindows.Covered;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertStateEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertStateRepository;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Evaluates one cluster's rules of one kind (design.md decision 3) — called
 * by {@link AlertScrapeListener} right after the scrape tier that kind's data
 * source depends on has persisted, never from an independent timer. DB-only:
 * reads already-persisted {@code subscription_snapshot}/{@code metric_sample}/HA state
 * and writes {@code alert_state}/{@code alert_firing}/{@code alert_delivery} —
 * no broker I/O, preserving ADR-0015's rule that network calls never share a
 * transaction with persistence.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class AlertEvaluator {

    private final AlertRuleRepository rules;
    private final AlertStateRepository states;
    private final AlertFiringRepository firings;
    private final AlertDeliveryRepository deliveries;
    private final AlertRuleChannelRepository ruleChannels;
    /**
     * Every rule kind's predicate, in {@code @Order} sequence — derived metrics ahead of
     * the raw gauge and rate conditions, which match on broader sets. Injected as a list
     * rather than named one by one so a module that may depend on alerting can contribute
     * a kind without this class knowing its type (ADR-0089).
     */
    private final List<AlertCondition> conditions;

    /** The state of Rahdar itself that installation-scoped rules read (ADR-0135). */
    private final List<InstallationSignalSource> installationSignals;

    private final ClusterDirectory clusters;
    private final SseHub hub;
    private final AlertPayloads payloads;
    private final TransactionTemplate transactions;
    private final JdbcTemplate jdbc;
    private final MaintenanceWindows maintenance;

    /** Why an alert ended without its condition ending. */
    public enum ClosedBecause {
        RULE_DISABLED,
        RULE_DELETED
    }

    public void evaluate(UUID clusterId, String kind) {
        boolean anyTransition = false;
        for (AlertRuleEntity rule : rules.findByClusterIdAndKindAndEnabledTrue(clusterId, kind)) {
            AlertRuleSpec spec = specOf(rule);
            AlertCondition condition = conditionFor(spec);
            if (condition != null) {
                anyTransition |= alone(rule, () -> condition.evaluate(clusterId, spec));
            }
        }
        if (anyTransition) {
            hub.publish(clusterId, "alerts");
        }
    }

    /**
     * Evaluates the enabled installation-scoped rules of one kind (ADR-0135), through the same
     * debounce, history and delivery as a cluster's, with no cluster anywhere. Called when fresh
     * storage numbers exist, not per cluster, so a condition fires once however many clusters
     * there are.
     */
    public void evaluateInstallation(String kind) {
        boolean anyTransition = false;
        for (AlertRuleEntity rule : rules.findByClusterIdIsNullAndKindAndEnabledTrue(kind)) {
            InstallationSignalSource source = installationSignals.stream()
                    .filter(s -> s.condition().equals(rule.getStateCondition()))
                    .findFirst()
                    .orElse(null);
            if (source == null) {
                log.warn("Installation alert rule {} has an unrecognised condition; skipping", rule.getId());
                continue;
            }
            // Read outside the rule's transaction: one store that cannot be read would abort it for all the others.
            Evaluation evaluation;
            try {
                evaluation = source.evaluate();
            } catch (RuntimeException e) {
                log.warn("Installation alert rule {} was not evaluated: {}", rule.getId(), e.toString());
                continue;
            }
            anyTransition |= alone(rule, () -> evaluation);
        }
        if (anyTransition) {
            changed(null);
        }
    }

    /**
     * One rule in its own transaction, so a rule that fails takes no other with it, and under a lock, because two
     * tiers and two replicas can reach the same rule at once and would each send its alert. The one that comes second
     * leaves the rule to the first. The lock is taken before the condition is read: a reading from before the first
     * one committed would undo it.
     */
    private boolean alone(AlertRuleEntity rule, Supplier<Evaluation> condition) {
        try {
            return Boolean.TRUE.equals(transactions.execute(status -> {
                Boolean locked = jdbc.queryForObject(
                        "SELECT pg_try_advisory_xact_lock(hashtextextended(?, 0))",
                        Boolean.class,
                        "alert_rule|" + rule.getId());
                // Read again under the lock: a rule switched off, or gone, since it was listed must not page anybody.
                return Boolean.TRUE.equals(locked) && stillEnabled(rule.getId()) && advance(rule, condition.get());
            }));
        } catch (RuntimeException e) {
            log.warn("Alert rule {} was not evaluated: {}", rule.getId(), e.toString());
            return false;
        }
    }

    private boolean stillEnabled(UUID ruleId) {
        return jdbc.queryForList("SELECT enabled FROM alert_rule WHERE id = ?", Boolean.class, ruleId)
                .contains(true);
    }

    /**
     * Ends what a rule has firing because the rule itself ends: nothing would judge it any more, so it would stay open
     * for ever, here and at whoever was paged. Runs in the caller's transaction, with the change of the rule.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void close(AlertRuleEntity rule, ClosedBecause because) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", _ -> {}, "alert_rule|" + rule.getId());
        if (because == ClosedBecause.RULE_DELETED) {
            jdbc.update(
                    "UPDATE alert_firing SET rule_name = ? WHERE rule_id = ? AND rule_name IS NULL",
                    rule.getName(),
                    rule.getId());
        }
        Instant now = Instant.now();
        List<Change> closed = new ArrayList<>();
        for (AlertFiringEntity firing : firings.findByRuleIdAndResolvedAtIsNull(rule.getId())) {
            firing.close(now, because.name());
            firings.save(firing);
            closed.add(new Change(
                    new AlertPayloads.Item(
                            firing.getSubjectKey(), TransitionKind.RESOLVED, firing.getValue(), firing.getSeq()),
                    firing.getHeldSince() != null));
        }
        states.deleteAll(states.findByRuleId(rule.getId()));
        if (!closed.isEmpty()) {
            send(rule, closed);
            changed(rule.getClusterId());
        }
    }

    /**
     * Ends what is still open of rules that are off or gone: from before a rule's end closed its alerts, or of a rule that
     * was being judged at the moment it was switched off.
     */
    public void closeLeftOpen() {
        List<UUID> disabled = jdbc.queryForList("""
                SELECT DISTINCT r.id FROM alert_firing f JOIN alert_rule r ON r.id = f.rule_id
                 WHERE f.resolved_at IS NULL AND NOT r.enabled
                """, UUID.class);
        for (UUID id : disabled) {
            transactions.executeWithoutResult(_ -> rules.findWithLockById(id)
                    .filter(rule -> !rule.isEnabled())
                    .ifPresent(rule -> close(rule, ClosedBecause.RULE_DISABLED)));
        }
        jdbc.update("""
                UPDATE alert_firing f SET resolved_at = now(), closed_because = ?
                 WHERE f.resolved_at IS NULL AND NOT EXISTS (SELECT 1 FROM alert_rule r WHERE r.id = f.rule_id)
                """, ClosedBecause.RULE_DELETED.name());
    }

    /** Sends the alerts that maintenance held back, that still fire, and that no window covers any more. */
    public void sendHeld() {
        List<UUID> ruleIds = jdbc.queryForList(
                "SELECT DISTINCT rule_id FROM alert_firing WHERE resolved_at IS NULL AND held_since IS NOT NULL",
                UUID.class);
        for (UUID ruleId : ruleIds) {
            try {
                transactions.executeWithoutResult(_ -> rules.findById(ruleId).ifPresent(this::sendHeld));
            } catch (RuntimeException e) {
                log.warn("The alerts of rule {} held by maintenance were not sent: {}", ruleId, e.toString());
            }
        }
    }

    /** Under the rule's lock, so that an alert that ends at this moment is told of once, in order, or not at all. */
    private void sendHeld(AlertRuleEntity rule) {
        jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", _ -> {}, "alert_rule|" + rule.getId());
        Covered covered = maintenance.now(rule.getClusterId());
        // Its condition is over and only the wait before it counts as ended is not: nobody is woken for that. It ends
        // unsent, or reads as active again and is sent the next time.
        Set<String> ending = states.findByRuleId(rule.getId()).stream()
                .filter(s -> s.getSince() != null)
                .map(AlertStateEntity::getSubjectKey)
                .collect(Collectors.toSet());
        List<AlertPayloads.Item> due = new ArrayList<>();
        for (AlertFiringEntity firing : firings.findByRuleIdAndResolvedAtIsNull(rule.getId())) {
            if (firing.getHeldSince() != null
                    && !ending.contains(firing.getSubjectKey())
                    && !covered.covers(firing.getSubjectKey())) {
                firing.setHeldSince(null);
                firings.save(firing);
                due.add(new AlertPayloads.Item(
                        firing.getSubjectKey(), TransitionKind.FIRED, firing.getValue(), firing.getSeq()));
            }
        }
        if (!due.isEmpty()) {
            enqueueDelivery(rule, due);
            changed(rule.getClusterId());
        }
    }

    /** The stream is per cluster, and an installation's alert shows in every cluster's view. */
    private void changed(UUID clusterId) {
        if (clusterId != null) {
            hub.publish(clusterId, "alerts");
        } else {
            clusters.clusters().forEach(c -> hub.publish(c.getId(), "alerts"));
        }
    }

    /** Runs one rule's evaluation through state, history and delivery; whether anything changed. */
    private boolean advance(AlertRuleEntity rule, Evaluation evaluation) {
        List<Change> changes = process(rule, evaluation);
        send(rule, changes);
        return !changes.isEmpty();
    }

    private AlertCondition conditionFor(AlertRuleSpec rule) {
        for (AlertCondition condition : conditions) {
            if (condition.supports(rule)) {
                return condition;
            }
        }
        log.warn("Alert rule {} has an unrecognised metric '{}'; skipping", rule.id(), rule.metric());
        return null;
    }

    /** The exported projection a condition evaluates, so none of them sees the entity. */
    static AlertRuleSpec specOf(AlertRuleEntity rule) {
        return new AlertRuleSpec(
                rule.getId(),
                rule.isThreshold(),
                rule.getMetric(),
                rule.getComparator(),
                rule.getThreshold(),
                rule.getScope(),
                rule.getStateCondition());
    }

    /** What changed on an alert, and whether nobody is told: it is held back by maintenance, or was until it ended. */
    private record Change(AlertPayloads.Item item, boolean silent) {}

    private void send(AlertRuleEntity rule, List<Change> changes) {
        List<AlertPayloads.Item> told =
                changes.stream().filter(c -> !c.silent()).map(Change::item).toList();
        if (!told.isEmpty()) {
            enqueueDelivery(rule, told);
        }
    }

    private List<Change> process(AlertRuleEntity rule, Evaluation evaluation) {
        if (evaluation.undecided()) {
            return List.of();
        }
        Instant now = Instant.now();
        Map<String, AlertStateEntity> bySubject = new HashMap<>();
        for (AlertStateEntity s : states.findByRuleId(rule.getId())) {
            bySubject.put(s.getSubjectKey(), s);
        }

        // A subject that cannot be judged this tick keeps its state: it neither fires nor resolves.
        evaluation.unknown().keySet().forEach(bySubject::remove);
        List<Change> transitions = new ArrayList<>();
        for (String subject : evaluation.universe()) {
            AlertStateEntity state = bySubject.remove(subject);
            boolean isNew = state == null;
            if (isNew) {
                state = new AlertStateEntity(rule.getId(), subject);
            }
            boolean active = evaluation.active().containsKey(subject);
            Double value = evaluation.active().get(subject);

            Transition t =
                    AlertStateMachine.advance(state, active, value, rule.getForSeconds(), resolveSeconds(rule), now);
            if (!"OK".equals(state.getState())) {
                states.save(state);
            } else if (!isNew) {
                states.delete(state);
            }
            if (t != null) {
                transitions.add(recordHistory(rule, t, now));
            }
        }

        // Subjects with a tracked state that vanished from this tick's universe
        // (e.g. a deleted queue) resolve rather than being left stuck forever.
        for (AlertStateEntity orphan : bySubject.values()) {
            if ("FIRING".equals(orphan.getState())) {
                Transition t = new Transition(orphan.getSubjectKey(), TransitionKind.RESOLVED, orphan.getLastValue());
                transitions.add(recordHistory(rule, t, now));
            }
            states.delete(orphan);
        }
        return transitions;
    }

    /**
     * A cluster's state rule holds its resolution, because a broker that flaps drives it. A threshold's does not, nor
     * does an installation's rule: its readings are an hour apart, so a hold would only add one more hour.
     */
    private static int resolveSeconds(AlertRuleEntity rule) {
        return "STATE".equals(rule.getKind()) && rule.getClusterId() != null
                ? AlertStateMachine.STATE_RESOLVE_SECONDS
                : 0;
    }

    private Change recordHistory(AlertRuleEntity rule, Transition t, Instant now) {
        if (t.kind() == TransitionKind.FIRED) {
            AlertFiringEntity firing = new AlertFiringEntity(
                    rule.getClusterId(), rule.getId(), t.subjectKey(), rule.getSeverity(), t.value(), now);
            firing.setRuleName(rule.getName());
            boolean held = maintenance.now(rule.getClusterId()).covers(t.subjectKey());
            if (held) {
                firing.setHeldSince(now);
            }
            return new Change(AlertPayloads.Item.of(t, firings.save(firing).getSeq()), held);
        }
        return firings.findFirstByRuleIdAndSubjectKeyAndResolvedAtIsNull(rule.getId(), t.subjectKey())
                .map(f -> {
                    f.resolve(now);
                    // Whoever never heard of it does not hear that it is over.
                    return new Change(AlertPayloads.Item.of(t, firings.save(f).getSeq()), f.getHeldSince() != null);
                })
                .orElseGet(() -> new Change(AlertPayloads.Item.of(t, null), false));
    }

    /** One delivery row per bound channel, carrying every transition this tick produced for the rule. */
    private void enqueueDelivery(AlertRuleEntity rule, List<AlertPayloads.Item> transitions) {
        List<UUID> channelIds = ruleChannels.findByRuleId(rule.getId()).stream()
                .map(rc -> rc.getChannelId())
                .toList();
        if (channelIds.isEmpty()) {
            return;
        }
        String json = payloads.build(
                rule.getId(), rule.getName(), rule.getSeverity(), rule.getClusterId(), transitions, Instant.now());
        for (UUID channelId : channelIds) {
            deliveries.save(new AlertDeliveryEntity(rule.getId(), channelId, json));
        }
    }
}
