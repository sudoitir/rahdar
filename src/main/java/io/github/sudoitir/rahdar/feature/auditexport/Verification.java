package io.github.sudoitir.rahdar.feature.auditexport;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One verification of the chain.
 *
 * @param finishedAt null while it runs
 * @param heads the heads it compares with
 * @param auditEventId the audit event that is opened when it is asked for and gets its outcome when it ends
 * @param version changes with every page, so only one replica goes on with it
 */
public record Verification(
        UUID id,
        AuditVerificationStatus status,
        String requestedBy,
        Instant requestedAt,
        Instant finishedAt,
        List<ChainHead> heads,
        VerificationProgress progress,
        Long auditEventId,
        int version) {

    /** What a run that got to its end says. */
    static AuditVerificationStatus verdict(VerificationProgress p) {
        if (p.findings() > 0) {
            return AuditVerificationStatus.BROKEN;
        }
        if (p.lacking()) {
            return AuditVerificationStatus.INCOMPLETE;
        }
        return p.limited() ? AuditVerificationStatus.VERIFIED_WITHIN_RETENTION : AuditVerificationStatus.VERIFIED;
    }
}
