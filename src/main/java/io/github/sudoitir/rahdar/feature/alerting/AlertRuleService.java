package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.AlertEvaluator.ClosedBecause;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity.Condition;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertRuleView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.PluginMetricView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Alert rule CRUD. Every mutation passes the approval gate and is audited once it is
 * committed: rule/channel changes are operator actions; the firings a rule later
 * produces are not (alerting spec).
 */
@Service
@RequiredArgsConstructor
public class AlertRuleService {

    private static final String AUDIT_TARGET = "ALERT_RULE";
    private static final int MAX_RUNBOOK = 2000;
    private static final Set<String> STATE_CONDITIONS = Set.of(
            "SPLIT_BRAIN",
            "NODE_DOWN",
            "REPLICATION_BEHIND",
            "CLUSTER_DEGRADED",
            "CLOCK_SKEW",
            "CONFIG_DRIFT",
            "SETUP_RISK");

    /** What an installation-scoped rule may watch (ADR-0135); a cluster's rules never may, and vice versa. */
    private static final Set<String> INSTALLATION_CONDITIONS =
            Set.of("STORAGE_QUOTA", "STORAGE_HEALTH", "AUDIT_DELIVERY");

    private static final Set<String> SEVERITIES = Set.of("INFO", "WARNING", "CRITICAL");

    private static final Set<String> COMPARATORS = Set.of("GT", "GTE", "LT", "LTE", "EQ", "NE");

    private final AlertRuleRepository rules;
    private final AlertRuleChannelRepository ruleChannels;
    private final NotificationChannelRepository channels;
    private final AuditService audit;
    private final ActorResolver actorResolver;
    private final AlertViewMapper mapper;
    private final ClusterAccessGuard clusterAccess;
    private final PermissionResolver perm;
    private final ClusterKinds clusterKinds;
    private final PluginMetricCondition pluginMetrics;
    private final ObjectMapper json;
    private final OperationGate gate;
    private final AlertEvaluator evaluator;
    private final AuditedChange changes;

    /** Every rule kind's predicate, so validation accepts exactly what evaluation can run. */
    private final List<AlertCondition> conditions;

    /**
     * The cluster's rules and, for a caller with the global grant, the installation's (ADR-0135),
     * which every cluster's alerts view shows.
     */
    @Transactional(readOnly = true)
    public List<AlertRuleView> list(UUID clusterId) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_READ);
        return rules.findVisible(clusterId, perm.can(AlertPermissions.ALERT_READ)).stream()
                .filter(r -> seen(clusterId, r))
                .map(r -> view(r, channelIds(r.getId())))
                .toList();
    }

    /** The metrics of running plugins a threshold rule may watch (ADR-0113). */
    public List<PluginMetricView> pluginMetrics(UUID clusterId) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_READ);
        return pluginMetrics.declared().stream()
                .map(d -> new PluginMetricView(
                        d.metric().name(),
                        d.plugin(),
                        d.metric().description(),
                        d.metric().unit(),
                        d.metric().subject()))
                .sorted(Comparator.comparing(PluginMetricView::metric))
                .toList();
    }

    /** What the gate holds of adding a rule to a cluster. */
    record AlertRuleCreateParams(UUID clusterId, AlertRuleFacts rule) {}

    /**
     * What the gate holds of changing a rule.
     *
     * @param clusterId the cluster it was reached through, whose holders may change it
     * @param installation it is a rule of the installation, whichever cluster it was reached through
     */
    record AlertRuleUpdateParams(
            UUID clusterId, UUID ruleId, boolean installation, AlertRuleFacts before, AlertRuleFacts after) {}

    /** What the gate holds of deleting a rule; see {@link AlertRuleUpdateParams}. */
    record AlertRuleDeleteParams(UUID clusterId, UUID ruleId, boolean installation, AlertRuleFacts before) {}

    public AlertRuleView create(UUID clusterId, AlertRuleRequest request) {
        return gatedCreate(planCreate(clusterId, request));
    }

    public AlertRuleView update(UUID clusterId, UUID ruleId, AlertRuleRequest request) {
        return gatedUpdate(planUpdate(clusterId, ruleId, request));
    }

    public void delete(UUID clusterId, UUID ruleId) {
        gatedDelete(planDelete(clusterId, ruleId));
    }

    // ---- for the gate: each checks the permission before anything else ---------------------

    AlertRuleCreateParams planCreate(UUID clusterId, AlertRuleRequest request) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_WRITE);
        AlertRuleEntity rule = validated(request, false);
        SystemRules.requireOn(clusterKinds.systemId(clusterId), rule);
        requireMayWatch(clusterId, rule);
        List<UUID> channelIds = request.channelIds() == null ? List.of() : request.channelIds();
        return new AlertRuleCreateParams(
                clusterId, AlertRuleFacts.of(rule, request.enabled(), requireChannels(channelIds)));
    }

    AlertRuleUpdateParams planUpdate(UUID clusterId, UUID ruleId, AlertRuleRequest request) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_WRITE);
        AlertRuleEntity existing = requireRule(clusterId, ruleId);
        boolean installation = existing.getClusterId() == null;
        AlertRuleEntity updated = validated(request, installation);
        if (!installation) {
            SystemRules.requireOn(clusterKinds.systemId(clusterId), updated);
        }
        requireMayWatch(clusterId, updated);
        return new AlertRuleUpdateParams(
                clusterId,
                ruleId,
                installation,
                factsOf(existing),
                AlertRuleFacts.of(updated, request.enabled(), requireChannels(request.channelIds())));
    }

    AlertRuleDeleteParams planDelete(UUID clusterId, UUID ruleId) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_WRITE);
        AlertRuleEntity rule = requireRule(clusterId, ruleId);
        return new AlertRuleDeleteParams(clusterId, ruleId, rule.getClusterId() == null, factsOf(rule));
    }

    /** The key of the rule as it is now, for a request that is held: another key refuses it. */
    String stateNow(AlertRuleCreateParams p) {
        return SeenState.key(planCreate(p.clusterId(), p.rule().toRequest()).rule());
    }

    String stateNow(AlertRuleUpdateParams p) {
        return SeenState.key(
                planUpdate(p.clusterId(), p.ruleId(), p.after().toRequest()).before());
    }

    String stateNow(AlertRuleDeleteParams p) {
        return SeenState.key(planDelete(p.clusterId(), p.ruleId()).before());
    }

    /** Runs an approved change as its requester, against the rule it was asked for. */
    void replay(AlertRuleCreateParams p) {
        planCreate(p.clusterId(), p.rule().toRequest());
        gatedCreate(p);
    }

    void replay(AlertRuleUpdateParams p) {
        planUpdate(p.clusterId(), p.ruleId(), p.after().toRequest());
        gatedUpdate(p);
    }

    void replay(AlertRuleDeleteParams p) {
        planDelete(p.clusterId(), p.ruleId());
        gatedDelete(p);
    }

    // ---- the changes ------------------------------------------------------------------------

    @Gated("alert-rule.create")
    private AlertRuleView gatedCreate(AlertRuleCreateParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin("CREATE_ALERT_RULE", p.rule().name(), p.clusterId(), kind(p.rule()));
            return changes.run(event, () -> {
                AlertRuleEntity rule = validated(p.rule().toRequest(), false);
                rule.setClusterId(p.clusterId());
                rule.setEnabled(p.rule().enabled());
                rule.setRunbookUrl(blankToNull(rule.getRunbookUrl()));
                rules.save(rule);
                bindChannels(rule.getId(), p.rule().channelIds());
                return view(rule, channelIds(rule.getId()));
            });
        });
    }

    @Gated("alert-rule.update")
    private AlertRuleView gatedUpdate(AlertRuleUpdateParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin(
                    "UPDATE_ALERT_RULE", p.before().name(), p.installation() ? null : p.clusterId(), kind(p.after()));
            return changes.run(event, () -> {
                AlertRuleEntity existing = requireUnchanged(p.clusterId(), p.ruleId(), p.before());
                AlertRuleEntity updated =
                        validated(p.after().spelledAs(factsOf(existing), json).toRequest(), p.installation());
                existing.setName(updated.getName());
                existing.setKind(updated.getKind());
                existing.setMetric(updated.getMetric());
                existing.setComparator(updated.getComparator());
                existing.setThreshold(updated.getThreshold());
                existing.setStateCondition(updated.getStateCondition());
                existing.setForSeconds(updated.getForSeconds());
                existing.setSeverity(updated.getSeverity());
                existing.setScope(updated.getScope());
                existing.setEnabled(p.after().enabled());
                if (updated.getRunbookUrl() != null) {
                    existing.setRunbookUrl(blankToNull(updated.getRunbookUrl()));
                }
                rules.save(existing);
                if (!existing.isEnabled()) {
                    // Before its channels change: those that heard of an alert are the ones to hear that it is over.
                    evaluator.close(existing, ClosedBecause.RULE_DISABLED);
                }

                if (p.after().channelIds() != null) {
                    ruleChannels.deleteByRuleId(p.ruleId());
                    ruleChannels.flush();
                    bindChannels(p.ruleId(), p.after().channelIds());
                }
                return view(existing, channelIds(p.ruleId()));
            });
        });
    }

    @Gated("alert-rule.delete")
    private void gatedDelete(AlertRuleDeleteParams p) {
        gate.run(Operation.of(p), () -> {
            AuditEvent event =
                    begin("DELETE_ALERT_RULE", p.before().name(), p.installation() ? null : p.clusterId(), Map.of());
            return changes.run(event, () -> {
                AlertRuleEntity rule = requireUnchanged(p.clusterId(), p.ruleId(), p.before());
                evaluator.close(rule, ClosedBecause.RULE_DELETED);
                // Cascades alert_state and alert_rule_channel. What it fired stays, as does what is still to be sent.
                rules.delete(rule);
                return p.ruleId();
            });
        });
    }

    private static String blankToNull(String text) {
        return text == null || text.isBlank() ? null : text;
    }

    private AuditEvent begin(String action, String name, UUID clusterId, Map<String, ?> params) {
        return audit.begin(actorResolver.resolve(), action, AUDIT_TARGET, name, clusterId, null, params, false);
    }

    private static Map<String, ?> kind(AlertRuleFacts rule) {
        return Map.of("kind", rule.kind());
    }

    /** The rule, locked until the change commits, so nobody changes it after this looked. */
    private AlertRuleEntity requireUnchanged(UUID clusterId, UUID ruleId, AlertRuleFacts seen) {
        AlertRuleEntity rule = requireVisible(clusterId, ruleId, rules.findWithLockById(ruleId));
        SeenState.requireSame(seen, factsOf(rule));
        return rule;
    }

    private AlertRuleFacts factsOf(AlertRuleEntity rule) {
        return AlertRuleFacts.of(rule, rule.isEnabled(), channelIds(rule.getId()));
    }

    /** The channels a rule asks for, all of which must exist; {@code null} when a change leaves them as they are. */
    private List<UUID> requireChannels(List<UUID> channelIds) {
        if (channelIds == null) {
            return null;
        }
        for (UUID channelId : channelIds) {
            if (channelId == null || !channels.existsById(channelId)) {
                throw new NotFoundException("NotificationChannel", channelId);
            }
        }
        return channelIds;
    }

    // ---- what a caller may see of a rule -------------------------------------------------

    /**
     * Alert permissions are held on the cluster, through a grant, and never through a team. A threshold rule
     * watches queues, which it names by a pattern, so a rule is seen and changed by a caller who may read
     * every queue that pattern can match, and a state rule or the installation's, which watch no queue, by
     * any holder of the permission.
     */
    public boolean seen(UUID clusterId, AlertRuleEntity rule) {
        return rule.getClusterId() == null
                || !rule.isThreshold()
                || clusterAccess.mayOnAll(
                        clusterId,
                        ResourceType.SUBSCRIPTION,
                        AlertScope.parse(rule.getScope(), json).subscriptionNames(),
                        Permissions.SUBSCRIPTION_READ);
    }

    /** A rule is created or changed only to watch queues the caller may read: it would report on the rest. */
    private void requireMayWatch(UUID clusterId, AlertRuleEntity rule) {
        if (rule.isThreshold()) {
            clusterAccess.requireOnAll(
                    clusterId,
                    ResourceType.SUBSCRIPTION,
                    AlertScope.parse(rule.getScope(), json).subscriptionNames(),
                    Permissions.SUBSCRIPTION_READ);
        }
    }

    // ---- helpers ------------------------------------------------------------

    /**
     * The rule a request asks for on a cluster, refused as a save would refuse it. It checks the rule and not the
     * caller.
     */
    AlertRuleEntity checked(UUID clusterId, String system, AlertRuleRequest request) {
        AlertRuleEntity rule = validated(request, false);
        rule.setClusterId(clusterId);
        SystemRules.requireOn(system, rule);
        return rule;
    }

    /** The system the cluster runs, which {@link #checked} needs once for all its rules. */
    String systemOf(UUID clusterId) {
        return clusterKinds.systemId(clusterId);
    }

    private AlertRuleEntity validated(AlertRuleRequest r, boolean installation) {
        AlertRuleEntity rule = validatedCondition(r, installation);
        rule.setRunbookUrl(validatedRunbook(r.runbookUrl()));
        return rule;
    }

    /** Null and empty say something else in a change, so both stay what they are. */
    private static String validatedRunbook(String url) {
        if (url == null || url.isBlank()) {
            return url == null ? null : "";
        }
        if (url.length() > MAX_RUNBOOK) {
            throw new IllegalArgumentException("runbookUrl: at most " + MAX_RUNBOOK + " characters.");
        }
        URI address;
        try {
            address = URI.create(url.strip());
        } catch (IllegalArgumentException _) {
            throw new IllegalArgumentException("runbookUrl: not an address.");
        }
        boolean web = "https".equalsIgnoreCase(address.getScheme()) || "http".equalsIgnoreCase(address.getScheme());
        if (!web || address.getHost() == null || address.getUserInfo() != null) {
            throw new IllegalArgumentException("runbookUrl: use an http or https address without a user name.");
        }
        return address.toString();
    }

    private AlertRuleEntity validatedCondition(AlertRuleRequest r, boolean installation) {
        if (!SEVERITIES.contains(r.severity())) {
            throw new IllegalArgumentException("unknown severity: " + r.severity());
        }
        if (installation && !"STATE".equals(r.kind())) {
            throw new IllegalArgumentException("an installation rule must be a state rule");
        }
        if ("METRIC_THRESHOLD".equals(r.kind())) {
            return validatedThreshold(r);
        }
        if ("STATE".equals(r.kind())) {
            return validatedState(r, installation);
        }
        throw new IllegalArgumentException("unknown rule kind: " + r.kind());
    }

    private AlertRuleEntity validatedThreshold(AlertRuleRequest r) {
        if (r.metric() == null || r.comparator() == null || r.threshold() == null) {
            throw new IllegalArgumentException("metric, comparator, and threshold are required for a threshold rule");
        }
        if (!COMPARATORS.contains(r.comparator())) {
            throw new IllegalArgumentException("unknown comparator: " + r.comparator());
        }
        // Ask the conditions themselves what they can evaluate, rather than naming two
        // of them here. The hard-coded pair rejected every derived metric — including
        // ackRatePerConsumer, which ADR-0044 ships a template for and which therefore
        // could not be saved through this API at all (ADR-0089).
        AlertRuleSpec probe = new AlertRuleSpec(null, true, r.metric(), r.comparator(), r.threshold(), r.scope(), null);
        if (conditions.stream().noneMatch(c -> c.supports(probe))) {
            throw new IllegalArgumentException("unknown metric: " + r.metric());
        }
        if (r.stateCondition() != null) {
            throw new IllegalArgumentException("a threshold rule must not set stateCondition");
        }
        return AlertRuleEntity.threshold(
                null,
                r.name(),
                new Condition(r.metric(), r.comparator(), r.threshold()),
                r.forSeconds(),
                r.severity(),
                r.scope());
    }

    private AlertRuleEntity validatedState(AlertRuleRequest r, boolean installation) {
        Set<String> allowed = installation ? INSTALLATION_CONDITIONS : STATE_CONDITIONS;
        if (r.stateCondition() == null || !allowed.contains(r.stateCondition())) {
            throw new IllegalArgumentException("unknown stateCondition: " + r.stateCondition());
        }
        if (r.metric() != null || r.comparator() != null || r.threshold() != null) {
            throw new IllegalArgumentException("a state rule must not set metric/comparator/threshold");
        }
        return AlertRuleEntity.state(null, r.name(), r.stateCondition(), r.forSeconds(), r.severity());
    }

    /** A rule as its own list shows it, for a caller who may see it. */
    AlertRuleView viewOf(AlertRuleEntity rule) {
        return view(rule, channelIds(rule.getId()));
    }

    /** A rule on a plugin metric whose plugin is not running has no source (ADR-0113). */
    private AlertRuleView view(AlertRuleEntity rule, List<UUID> channelIds) {
        return mapper.rule(rule, channelIds, !rule.isThreshold() || pluginMetrics.available(rule.getMetric()));
    }

    private void bindChannels(UUID ruleId, List<UUID> channelIds) {
        for (UUID channelId : channelIds) {
            ruleChannels.save(new AlertRuleChannelEntity(ruleId, channelId));
        }
    }

    private List<UUID> channelIds(UUID ruleId) {
        return ruleChannels.findByRuleId(ruleId).stream()
                .map(AlertRuleChannelEntity::getChannelId)
                .toList();
    }

    /**
     * The cluster's rule, or an installation rule when the caller holds the write grant globally:
     * an operator scoped to one cluster cannot silence the installation's alerts, and is told the
     * rule does not exist.
     */
    private AlertRuleEntity requireRule(UUID clusterId, UUID ruleId) {
        return requireVisible(clusterId, ruleId, rules.findById(ruleId));
    }

    private AlertRuleEntity requireVisible(UUID clusterId, UUID ruleId, Optional<AlertRuleEntity> found) {
        AlertRuleEntity rule = found.orElseThrow(() -> new NotFoundException("AlertRule", ruleId));
        boolean visible = rule.getClusterId() == null
                ? perm.can(AlertPermissions.ALERT_WRITE)
                : clusterId.equals(rule.getClusterId()) && seen(clusterId, rule);
        if (!visible) {
            throw new NotFoundException("AlertRule", ruleId);
        }
        return rule;
    }
}
