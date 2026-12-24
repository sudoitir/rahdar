package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.PermissionDef;

/** The audit chain and its verification. Module descriptor (ADR-0070, ADR-0306). */
public final class AuditExportModule {

    public static final String ID = "auditexport";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id(ID)
            .title("Audit export")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .apiPrefix("/api/v1/audit-chain")
            .permission(PermissionDef.global(
                    AuditExportPermissions.CHAIN, "Turn the audit chain on and off, and verify it"))
            .build();

    private AuditExportModule() {}
}
