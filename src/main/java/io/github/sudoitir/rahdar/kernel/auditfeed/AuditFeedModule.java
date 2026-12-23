package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.PermissionDef;

/**
 * Delivery of the audit trail to plugins, legal holds, and the retention that waits for both. Module descriptor
 * (ADR-0070, ADR-0190, ADR-0305).
 */
public final class AuditFeedModule {

    public static final String ID = "auditfeed";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id(ID)
            .title("Audit delivery")
            .kind(FeatureDescriptor.Kind.KERNEL)
            .required(true)
            .apiPrefix("/api/v1/legal-holds")
            .permission(
                    PermissionDef.global(AuditFeedPermissions.HOLD, "Place and release legal holds on audit records"))
            .settingKey(AuditFeedSettings.MAX_UNACKNOWLEDGED_AGE)
            .settingKey(AuditFeedSettings.TIMEOUT)
            .settingKey(AuditFeedSettings.ALERT_AFTER)
            .build();

    private AuditFeedModule() {}
}
