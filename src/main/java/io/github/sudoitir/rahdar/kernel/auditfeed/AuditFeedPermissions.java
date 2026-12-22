package io.github.sudoitir.rahdar.kernel.auditfeed;

/** The permission audit delivery and retention check. */
public final class AuditFeedPermissions {

    /**
     * Read, place and release legal holds on the audit trail of the whole installation (ADR-0303). No built-in role is
     * given it: only a role that holds everything, as the administrator's does, has it until someone grants it.
     */
    public static final String HOLD = "audit:hold";

    private AuditFeedPermissions() {}
}
