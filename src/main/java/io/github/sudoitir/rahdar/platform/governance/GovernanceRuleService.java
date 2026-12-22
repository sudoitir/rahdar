package io.github.sudoitir.rahdar.platform.governance;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.governance.internal.persistence.GovernanceRuleEntity;
import io.github.sudoitir.rahdar.platform.governance.internal.persistence.GovernanceRuleRepository;
import io.github.sudoitir.rahdar.platform.governance.web.GovernanceRuleViews.RuleRequest;
import io.github.sudoitir.rahdar.platform.governance.web.GovernanceRuleViews.RuleView;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Masking-rule administration (data-governance spec). Every write passes the approval gate, is audited
 * and bumps the policy version in the transaction that changes the rule, so a stored row can tell it was masked under an older policy.
 */
@Service
@RequiredArgsConstructor
public class GovernanceRuleService {

    static final String TARGET_TYPE = "GOVERNANCE_RULE";

    private final GovernanceRuleRepository rules;
    private final AuditService audit;
    private final ActorResolver actors;
    private final ApplicationEventPublisher events;
    private final RahdarBus bus;
    private final OperationGate gate;
    private final AuditedChange changes;

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_READ)")
    @Transactional(readOnly = true)
    public List<RuleView> list() {
        return rules.findAllByOrderByBuiltinDescCreatedAtAsc().stream()
                .map(GovernanceRuleService::toView)
                .toList();
    }

    /**
     * What the gate holds of adding a masking rule.
     *
     * @param exposure what is masked today and could be shown afterwards, which approval policies select on
     */
    record MaskingRuleCreateParams(RuleFacts rule, MaskingExposure exposure) {}

    /** What the gate holds of changing a masking rule. */
    record MaskingRuleUpdateParams(
            UUID ruleId, boolean builtin, RuleFacts before, RuleFacts after, MaskingExposure exposure) {}

    /** What the gate holds of deleting a masking rule. */
    record MaskingRuleDeleteParams(UUID ruleId, RuleFacts before, MaskingExposure exposure) {}

    /** The state a change is pinned to: the rule itself, and what changing it would expose now. */
    private record Pinned(RuleFacts rule, MaskingExposure exposure) {}

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public RuleView create(RuleRequest request) {
        return gatedCreate(planCreate(request));
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public RuleView update(UUID id, RuleRequest request) {
        return gatedUpdate(planUpdate(id, request));
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public void delete(UUID id) {
        gatedDelete(planDelete(id));
    }

    /** What {@link #create} would change. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public MaskingRuleCreateParams planCreate(RuleRequest request) {
        RuleFacts rule = RuleFacts.of(request, false);
        return new MaskingRuleCreateParams(rule, exposure(null, null, rule));
    }

    /** What {@link #update} would change. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public MaskingRuleUpdateParams planUpdate(UUID id, RuleRequest request) {
        GovernanceRuleEntity entity = require(id);
        if (entity.isBuiltin() && !sameFacts(entity, request)) {
            throw new ConflictException(
                    GovernanceProblems.BUILTIN_RULE_IMMUTABLE,
                    "Built-in rule '" + entity.getSelector() + "' can only be enabled or disabled.");
        }
        RuleFacts before = RuleFacts.of(entity);
        RuleFacts after = entity.isBuiltin()
                ? before.withEnabled(request.enabled())
                : RuleFacts.of(request, entity.isException()).spelledAs(before);
        return new MaskingRuleUpdateParams(id, entity.isBuiltin(), before, after, exposure(id, before, after));
    }

    /** What {@link #delete} would change. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public MaskingRuleDeleteParams planDelete(UUID id) {
        GovernanceRuleEntity entity = require(id);
        if (entity.isBuiltin()) {
            throw new ConflictException(
                    GovernanceProblems.BUILTIN_RULE_NOT_DELETABLE,
                    "Built-in rule '" + entity.getSelector() + "' cannot be deleted. Disable it instead.");
        }
        RuleFacts before = RuleFacts.of(entity);
        return new MaskingRuleDeleteParams(id, before, exposure(id, before, null));
    }

    // ---- for the gate --------------------------------------------------------------------------------

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public String stateNow(MaskingRuleCreateParams p) {
        return SeenState.key(new Pinned(null, exposure(null, null, p.rule())));
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public String stateNow(MaskingRuleUpdateParams p) {
        RuleFacts now = factsNow(p.ruleId());
        return SeenState.key(new Pinned(
                now,
                exposure(p.ruleId(), now, now == null ? p.after() : p.after().spelledAs(now))));
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public String stateNow(MaskingRuleDeleteParams p) {
        RuleFacts now = factsNow(p.ruleId());
        return SeenState.key(new Pinned(now, exposure(p.ruleId(), now, null)));
    }

    /** Runs an approved change as its requester. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public void replay(MaskingRuleCreateParams p) {
        gatedCreate(p);
    }

    /** Runs an approved change as its requester. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public void replay(MaskingRuleUpdateParams p) {
        gatedUpdate(p);
    }

    /** Runs an approved change as its requester. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public void replay(MaskingRuleDeleteParams p) {
        gatedDelete(p);
    }

    // ---- the changes ---------------------------------------------------------------------------------

    @Gated("masking-rule.create")
    private RuleView gatedCreate(MaskingRuleCreateParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = begin("CREATE_GOVERNANCE_RULE", p.rule().selector(), describe(p.rule()));
            return changes.run(event, () -> {
                lockPolicy();
                SeenState.requireSame(p.exposure(), exposure(null, null, p.rule()));
                RuleFacts rule = p.rule();
                GovernanceRuleEntity entity = new GovernanceRuleEntity(
                        rule.destinationPattern(),
                        rule.target(),
                        rule.selector(),
                        rule.dataClass(),
                        rule.action(),
                        false);
                entity.setEnabled(rule.enabled());
                GovernanceRuleEntity saved = rules.saveAndFlush(entity);
                changed();
                return toView(saved);
            });
        });
    }

    @Gated("masking-rule.update")
    private RuleView gatedUpdate(MaskingRuleUpdateParams p) {
        return gate.run(Operation.of(p), () -> {
            Map<String, Object> params = describe(p.after());
            params.put("wasEnabled", p.before().enabled());
            AuditEvent event = begin(
                    updateAction(p.before().enabled(), p.after().enabled()),
                    p.before().selector(),
                    params);
            return changes.run(event, () -> {
                lockPolicy();
                GovernanceRuleEntity entity = require(p.ruleId());
                RuleFacts now = RuleFacts.of(entity);
                RuleFacts after = p.after().spelledAs(now);
                SeenState.requireSame(p.before(), now);
                SeenState.requireSame(p.exposure(), exposure(p.ruleId(), now, after));
                entity.setDestinationPattern(after.destinationPattern());
                entity.setTarget(after.target());
                entity.setSelector(after.selector());
                entity.setDataClass(after.dataClass());
                entity.setAction(after.action());
                entity.setEnabled(after.enabled());
                GovernanceRuleEntity saved = rules.saveAndFlush(entity);
                changed();
                return toView(saved);
            });
        });
    }

    private static String updateAction(boolean wasEnabled, boolean enabled) {
        if (wasEnabled && !enabled) {
            return "DISABLE_GOVERNANCE_RULE";
        }
        return !wasEnabled && enabled ? "ENABLE_GOVERNANCE_RULE" : "UPDATE_GOVERNANCE_RULE";
    }

    @Gated("masking-rule.delete")
    private void gatedDelete(MaskingRuleDeleteParams p) {
        gate.run(Operation.of(p), () -> {
            AuditEvent event = begin(
                    "DELETE_GOVERNANCE_RULE",
                    p.before().selector(),
                    Map.of(
                            "target",
                            p.before().target(),
                            "dataClass",
                            p.before().dataClass()));
            return changes.run(event, () -> {
                lockPolicy();
                GovernanceRuleEntity entity = require(p.ruleId());
                RuleFacts now = RuleFacts.of(entity);
                SeenState.requireSame(p.before(), now);
                SeenState.requireSame(p.exposure(), exposure(p.ruleId(), now, null));
                rules.delete(entity);
                rules.flush();
                changed();
                return p.ruleId();
            });
        });
    }

    /**
     * Raises the policy version, first of all in the transaction of a change. Its row is held until the change commits,
     * so two changes never decide against the same rules: the later one reads what the earlier one wrote.
     */
    void lockPolicy() {
        rules.bumpPolicyVersion();
    }

    /**
     * Create a rule on behalf of another governance action (deciding a finding), already audited by it, which called
     * {@link #lockPolicy} first.
     */
    GovernanceRuleEntity createUnaudited(GovernanceRuleEntity entity) {
        GovernanceRuleEntity saved = rules.saveAndFlush(entity);
        changed();
        return saved;
    }

    /** What going from {@code before} to {@code after} can show that is masked now. */
    MaskingExposure exposure(UUID ruleId, RuleFacts before, RuleFacts after) {
        return MaskingExposure.of(
                before,
                after,
                rules.findAll().stream()
                        .filter(e -> !e.getId().equals(ruleId))
                        .collect(Collectors.toMap(GovernanceRuleEntity::getId, RuleFacts::of)));
    }

    private RuleFacts factsNow(UUID id) {
        return rules.findById(id).map(RuleFacts::of).orElse(null);
    }

    private void changed() {
        events.publishEvent(new PolicyStore.PolicyChanged());
        bus.publish(new ReplicaSignal("policy", ""));
    }

    private AuditEvent begin(String action, String targetName, Map<String, ?> params) {
        return audit.begin(actors.resolve(), action, TARGET_TYPE, targetName, null, null, params, false);
    }

    private GovernanceRuleEntity require(UUID id) {
        return rules.findById(id).orElseThrow(() -> new NotFoundException("governance rule", id));
    }

    private static boolean sameFacts(GovernanceRuleEntity e, RuleRequest r) {
        RuleFacts now = RuleFacts.of(e);
        return RuleFacts.of(r, e.isException()).withEnabled(now.enabled()).equals(now);
    }

    private static Map<String, Object> describe(RuleFacts r) {
        Map<String, Object> params = new HashMap<>();
        params.put("target", r.target());
        params.put("dataClass", r.dataClass());
        params.put("enabled", r.enabled());
        if (r.destinationPattern() != null) {
            params.put("destinationPattern", r.destinationPattern());
        }
        if (r.action() != null) {
            params.put("action", r.action());
        }
        return params;
    }

    static RuleView toView(GovernanceRuleEntity e) {
        DataClass dataClass = DataClass.valueOf(e.getDataClass());
        return new RuleView(
                e.getId(),
                e.getDestinationPattern(),
                e.getTarget(),
                e.getSelector(),
                dataClass.name(),
                dataClass.label(),
                e.getAction(),
                e.isException()
                        ? Action.CLEAR.name()
                        : dataClass.defaultAction().name(),
                e.isBuiltin(),
                e.isEnabled(),
                e.isException(),
                e.getUpdatedAt());
    }
}
