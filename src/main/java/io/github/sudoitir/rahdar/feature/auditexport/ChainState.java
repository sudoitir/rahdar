package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import java.time.Instant;

/**
 * How the chain stands.
 *
 * @param running whether records are being added
 * @param switchedAt when it was last turned on or off; null when it never was
 * @param headSeq the number of the newest entry; 0 when there was never one
 * @param accountedTo the time of the newest record that has an entry or that a GAP says is lost; null before the first
 * @param firstSeq the oldest entry still held; retention removed those before it
 * @param boundaryHash the hash of the entry before {@code firstSeq}
 * @param purgedPosition the place in the trail up to which records have no entry, because retention removed it or the
 *     chain began after them
 */
public record ChainState(
        boolean running,
        Instant switchedAt,
        String switchedBy,
        long headSeq,
        String headHash,
        Instant accountedTo,
        long firstSeq,
        String boundaryHash,
        AuditPosition purgedPosition,
        Instant purgedAt) {}
