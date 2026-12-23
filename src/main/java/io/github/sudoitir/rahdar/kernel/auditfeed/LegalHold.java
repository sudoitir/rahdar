package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import java.time.Instant;
import java.util.UUID;

/**
 * A legal hold: no audit record it covers is deleted until it is released (ADR-0305). It is kept for good afterwards.
 * Its id, author and times may come from where it was placed.
 *
 * @param clusterName what the cluster was called when the hold was placed; null when it names none
 * @param release who released it; null while it is active
 */
public record LegalHold(
        UUID id,
        String reason,
        AuditHold records,
        String clusterName,
        UUID placedBy,
        String placedByUsername,
        Instant placedAt,
        Release release) {

    public record Release(UUID releasedBy, String releasedByUsername, Instant releasedAt, String reason) {

        /** Without the reason, which is personal data and must not reach a log. */
        @Override
        public String toString() {
            return "Release[releasedAt=" + releasedAt + "]";
        }
    }

    public boolean active() {
        return release == null;
    }

    /** Without the reasons, which are personal data and must not reach a log. */
    @Override
    public String toString() {
        return "LegalHold[id=" + id + ", active=" + active() + "]";
    }
}
