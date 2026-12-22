package io.github.sudoitir.rahdar.kernel.approval.policy;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyCreateParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyDeleteParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyUpdateParams;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyFiles.PolicyImportParams;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The changes of approval policies, for the gate, and as operations that can be previewed and run by their type
 * (ADR-0282); an import comes with a file and has an endpoint of its own. Each could weaken the gate, so each is held as soon as there is a policy.
 */
@Configuration(proxyBeanMethods = false)
class PolicyOperations {

    static final String UNIT = "policies";

    @Bean
    GatedOperation<PolicyCreateParams> approvalPolicyCreateOperation(ApprovalPolicies policies) {
        return new OperationDeclaration<>(
                ApprovalPolicies.CREATE,
                PolicyCreateParams.class,
                _ -> ApprovalPolicies.TRAITS,
                _ -> OperationScope.GLOBAL,
                p -> "Create approval policy \"" + p.policy().name() + "\"",
                p -> PolicyRows.changed(null, p.policy()),
                p -> new Effect(
                        1,
                        UNIT,
                        policies.stateNow(p),
                        p.first()
                                ? "This is the first policy. From now on, changes to policies, to who may approve and to"
                                        + " approval providers need a second person too."
                                : null),
                policies::replay);
    }

    @Bean
    GatedOperation<PolicyUpdateParams> approvalPolicyUpdateOperation(ApprovalPolicies policies) {
        return new OperationDeclaration<>(
                ApprovalPolicies.UPDATE,
                PolicyUpdateParams.class,
                _ -> ApprovalPolicies.TRAITS,
                _ -> OperationScope.GLOBAL,
                p -> "Change approval policy \"" + p.before().name() + "\"",
                p -> PolicyRows.changed(p.before(), p.policy()),
                p -> new Effect(
                        1,
                        UNIT,
                        policies.stateNow(p),
                        "Requests that are already open keep the version that held them."),
                policies::replay);
    }

    @Bean
    GatedOperation<PolicyDeleteParams> approvalPolicyDeleteOperation(ApprovalPolicies policies) {
        return new OperationDeclaration<>(
                ApprovalPolicies.DELETE,
                PolicyDeleteParams.class,
                _ -> ApprovalPolicies.TRAITS,
                _ -> OperationScope.GLOBAL,
                p -> "Delete approval policy \"" + p.before().name() + "\""
                        + (p.last() ? ", which turns approvals off" : ""),
                PolicyOperations::deleted,
                p -> new Effect(
                        1,
                        UNIT,
                        policies.stateNow(p),
                        p.last()
                                ? "This is the last policy. No change needs a second person afterwards, and every open"
                                        + " request is cancelled."
                                : null),
                policies::replay);
    }

    @Bean
    GatedOperation<PolicyImportParams> approvalPolicyImportOperation(PolicyFiles files) {
        return new OperationDeclaration<>(
                ApprovalPolicies.IMPORT,
                PolicyImportParams.class,
                _ -> ApprovalPolicies.TRAITS,
                _ -> OperationScope.GLOBAL,
                PolicyOperations::imported,
                files::rows,
                p -> p.before().isEmpty()
                        ? new Effect(p.noticeRoutes().size(), "notification routes", files.stateNow(p), null)
                        : new Effect(
                                p.before().size(),
                                UNIT,
                                files.stateNow(p),
                                p.first()
                                        ? "These are the first policies. From now on, changes to policies, to who may approve"
                                                + " and to approval providers need a second person too."
                                        : "Requests that are already open keep the version that held them."),
                files::replay);
    }

    private static String imported(PolicyImportParams p) {
        List<String> what = new ArrayList<>();
        int policies = p.before().size();
        int routes = p.noticeRoutes().size();
        if (policies > 0) {
            what.add(policies + (policies == 1 ? " approval policy" : " approval policies"));
        }
        if (routes > 0) {
            what.add(routes + (routes == 1 ? " notification route" : " notification routes"));
        }
        return "Import " + String.join(" and ", what);
    }

    private static List<DisplayRow> deleted(PolicyDeleteParams p) {
        List<DisplayRow> rows = new ArrayList<>(PolicyRows.changed(p.before(), null));
        if (p.last()) {
            rows.add(new DisplayRow("Approvals", "on", "off"));
        }
        return rows;
    }

    // ---- by type -------------------------------------------------------------------------------------

    record CreateInput(@Schema(requiredMode = REQUIRED) ApprovalPolicyRequest policy) {}

    record UpdateInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the policy.")
            UUID policyId,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The version you are changing. Refused when there is a newer one.")
            Integer baseVersion,

            @Schema(requiredMode = REQUIRED, description = "What the policy says afterwards, in full.")
            ApprovalPolicyRequest policy) {}

    record DeleteInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the policy.")
            UUID policyId,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The version you are deleting. Refused when there is a newer one.")
            Integer baseVersion) {}

    @Bean
    PublishedOperation<CreateInput, PolicyCreateParams> publishedApprovalPolicyCreate(ApprovalPolicies policies) {
        return new PublishedDeclaration<>(
                PolicyCreateParams.class,
                CreateInput.class,
                "Creates an approval policy: the changes it covers wait until a second person approves them.",
                i -> policies.planCreate(i.policy().toDraft()));
    }

    @Bean
    PublishedOperation<UpdateInput, PolicyUpdateParams> publishedApprovalPolicyUpdate(ApprovalPolicies policies) {
        return new PublishedDeclaration<>(
                PolicyUpdateParams.class,
                UpdateInput.class,
                "Replaces what an approval policy says. Requests that are already open keep the version that held them.",
                i -> policies.planUpdate(
                        i.policyId(), i.baseVersion(), i.policy().toDraft()));
    }

    @Bean
    PublishedOperation<DeleteInput, PolicyDeleteParams> publishedApprovalPolicyDelete(ApprovalPolicies policies) {
        return new PublishedDeclaration<>(
                PolicyDeleteParams.class,
                DeleteInput.class,
                "Deletes an approval policy. Deleting the last one turns approvals off and cancels every open request.",
                i -> policies.planDelete(i.policyId(), i.baseVersion()));
    }
}
