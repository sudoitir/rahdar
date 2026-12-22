package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.PermissionDef;

/** The approval gate's engine and held operations. Module descriptor (ADR-0070, ADR-0179). */
public final class ApprovalModule {

    public static final String ID = "approvals";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id(ID)
            .title("Approvals")
            .kind(FeatureDescriptor.Kind.KERNEL)
            .required(true)
            .apiPrefix("/api/v1/held-operations")
            .apiPrefix("/api/v1/gate")
            .apiPrefix("/api/v1/operations")
            .apiPrefix("/api/v1/approval-policies")
            .permission(PermissionDef.cluster(
                    ApprovalPermissions.DECIDE, "Approve or reject requests that the approval policies hold"))
            .permission(PermissionDef.global(
                    ApprovalPermissions.MANAGE, "Choose which changes need a second person's approval"))
            .settingKey(ApprovalSettings.DECIDE_TIMEOUT)
            .settingKey(ApprovalSettings.MAX_HOLD)
            .settingKey(ApprovalSettings.RUN_WINDOW)
            .settingKey(ApprovalSettings.MAX_OPEN_PER_REQUESTER)
            .settingKey(ApprovalSettings.RUN_LEASE)
            .build();

    private ApprovalModule() {}
}
