package io.github.sudoitir.rahdar.feature.auditexport;

/** The permission the audit chain checks. */
public final class AuditExportPermissions {

    /**
     * Turn the chain over the audit trail on and off, read how it stands, and verify it (ADR-0304). It shows no audit
     * record: an entry is listed without its content. No built-in role is given it.
     */
    public static final String CHAIN = "audit:chain";

    private AuditExportPermissions() {}
}
