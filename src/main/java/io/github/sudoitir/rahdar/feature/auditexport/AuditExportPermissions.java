package io.github.sudoitir.rahdar.feature.auditexport;

/** The permissions the audit chain and its destinations check. */
public final class AuditExportPermissions {

    /**
     * Turn the chain over the audit trail on and off, read how it stands, and verify it (ADR-0306). It shows no audit
     * record: an entry is listed without its content. No built-in role is given it.
     */
    public static final String CHAIN = "audit:chain";

    /**
     * Send the audit trail to security tools (ADR-0307). Whoever has it can read every audit record at a place of their own
     * choice. No built-in role is given it.
     */
    public static final String FORWARD = "audit:forward";

    private AuditExportPermissions() {}
}
