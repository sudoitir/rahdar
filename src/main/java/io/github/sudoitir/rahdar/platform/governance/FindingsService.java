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
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.governance.internal.persistence.ClassificationFindingEntity;
import io.github.sudoitir.rahdar.platform.governance.internal.persistence.ClassificationFindingRepository;
import io.github.sudoitir.rahdar.platform.governance.internal.persistence.GovernanceRuleEntity;
import io.github.sudoitir.rahdar.platform.governance.web.FindingViews.FindingView;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The classification inbox (data-governance spec). Confirming a finding turns it into a rule for that field and
 * class; dismissing it records an exception so the detector stops masking that class there. Both pass the
 * approval gate and are audited, and neither ever sees a detected value — findings never held one.
 */
@Service
@RequiredArgsConstructor
public class FindingsService {

    static final String TARGET_TYPE = "CLASSIFICATION_FINDING";

    private final ClassificationFindingRepository findings;
    private final GovernanceRuleService rules;
    private final AuditService audit;
    private final ActorResolver actors;
    private final OperationGate gate;
    private final AuditedChange changes;

    /** Findings with {@code status}, newest first; every finding when {@code status} is null. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_READ)")
    @Transactional(readOnly = true)
    public List<FindingView> list(String status) {
        List<ClassificationFindingEntity> rows = status == null
                ? findings.findAllByOrderByLastSeenAtDesc()
                : findings.findByStatusOrderByLastSeenAtDesc(status);
        return rows.stream().map(FindingsService::toView).toList();
    }

    /**
     * What the gate holds of deciding a finding.
     *
     * @param mask true makes a rule that masks the field, false leaves this class of data clear in it
     * @param exposure what is masked today and could be shown afterwards
     */
    record MaskingFindingParams(
            UUID findingId,
            String destination,
            String location,
            String fieldPath,
            String dataClass,
            boolean mask,
            MaskingExposure exposure) {}

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public FindingView confirm(UUID id) {
        return gated(planDecision(id, true));
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public FindingView dismiss(UUID id) {
        return gated(planDecision(id, false));
    }

    /** What deciding the finding would change. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public MaskingFindingParams planDecision(UUID id, boolean mask) {
        ClassificationFindingEntity finding = require(id);
        requireOpen(finding);
        return new MaskingFindingParams(
                id,
                finding.getDestination(),
                finding.getLocation(),
                finding.getFieldPath(),
                finding.getDataClass(),
                mask,
                exposure(finding, mask));
    }

    /** Whether the finding is still open and what deciding it so would expose now, for the gate. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public String stateNow(MaskingFindingParams p) {
        ClassificationFindingEntity finding = require(p.findingId());
        return finding.getStatus() + '|' + SeenState.key(exposure(finding, p.mask()));
    }

    /** Runs an approved decision as its requester. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.platform.governance.GovernancePermissions).GOVERNANCE_WRITE)")
    public void replay(MaskingFindingParams p) {
        gated(p);
    }

    @Gated("masking-finding.decide")
    private FindingView gated(MaskingFindingParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = audit.begin(
                    actors.resolve(),
                    p.mask() ? "CONFIRM_FINDING" : "DISMISS_FINDING",
                    TARGET_TYPE,
                    p.destination() + " " + p.location() + ":" + p.fieldPath(),
                    null,
                    null,
                    Map.of(
                            "destination", p.destination(),
                            "location", p.location(),
                            "fieldPath", p.fieldPath(),
                            "dataClass", p.dataClass()),
                    false);
            return changes.run(event, () -> {
                rules.lockPolicy();
                ClassificationFindingEntity finding = require(p.findingId());
                requireOpen(finding);
                SeenState.requireSame(p.exposure(), exposure(finding, p.mask()));
                rules.createUnaudited(ruleFor(finding, p.mask()));
                finding.setStatus(p.mask() ? "CONFIRMED" : "DISMISSED");
                return toView(findings.save(finding));
            });
        });
    }

    private MaskingExposure exposure(ClassificationFindingEntity finding, boolean mask) {
        return rules.exposure(null, null, RuleFacts.of(ruleFor(finding, mask)));
    }

    /** The rule a decision makes: one that masks the field, or an exception that leaves the class clear in it. */
    private static GovernanceRuleEntity ruleFor(ClassificationFindingEntity finding, boolean mask) {
        return new GovernanceRuleEntity(
                finding.getDestination(),
                targetOf(finding.getLocation()),
                finding.getFieldPath(),
                finding.getDataClass(),
                mask ? null : Action.CLEAR.name(),
                !mask);
    }

    private ClassificationFindingEntity require(UUID id) {
        return findings.findById(id).orElseThrow(() -> new NotFoundException("classification finding", id));
    }

    private static void requireOpen(ClassificationFindingEntity finding) {
        if (!"OPEN".equals(finding.getStatus())) {
            throw new ConflictException(
                    GovernanceProblems.FINDING_ALREADY_DECIDED,
                    "This finding was already " + finding.getStatus().toLowerCase() + ". Change the rule instead.");
        }
    }

    private static String targetOf(String location) {
        return switch (Location.valueOf(location)) {
            case HEADER -> RuleTarget.HEADER.name();
            case PROPERTY -> RuleTarget.PROPERTY.name();
            case BODY -> RuleTarget.BODY_PATH.name();
        };
    }

    static FindingView toView(ClassificationFindingEntity e) {
        return new FindingView(
                e.getId(),
                e.getDestination(),
                e.getLocation(),
                e.getFieldPath(),
                e.getDataClass(),
                DataClass.valueOf(e.getDataClass()).label(),
                e.getStatus(),
                e.getHitCount(),
                e.getFirstSeenAt(),
                e.getLastSeenAt());
    }
}
