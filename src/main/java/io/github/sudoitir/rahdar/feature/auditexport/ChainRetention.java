package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditGap;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard;
import io.github.sudoitir.rahdar.kernel.core.StatementTimeout;
import io.github.sudoitir.rahdar.kernel.lifecycle.HousekeepingContributor;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleSql;
import io.github.sudoitir.rahdar.kernel.lifecycle.ManagedStore;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeEstimate;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreUsage;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The chain as a store of the data lifecycle (ADR-0306). An entry is a copy of an audit record, so it has a retention of
 * its own and is not kept for ever by default. Entries go from the oldest on, and the hash the oldest one left links to is
 * kept, so the rest stays provable.
 *
 * <p>Legal holds do not keep entries: a chain cannot keep one without all that follow it, which would keep copies of
 * everybody's records past their time because of one. It gives nothing up for a quota or for the size limit of the
 * database, like the trail itself.
 *
 * <p>An entry that a destination has not received waits for it, as long as the trail waits for whoever receives it. What is
 * removed after that is a gap for the destination (ADR-0307).
 */
@Component
@RequiredArgsConstructor
class ChainRetention implements ManagedStore, HousekeepingContributor {

    static final String ID = "audit-chain";

    /** An entry is kept for at least this long. */
    static final Duration LEAST = Duration.ofDays(7);

    private static final StoreDef DEF = new StoreDef(
            ID, "Audit chain", List.of("audit_chain_entry"), StoreDef.QuotaUnit.ROWS, Duration.ofDays(90), LEAST, null);

    private final JdbcTemplate jdbc;
    private final ChainStore chain;
    private final DestinationStore destinations;
    private final AuditFollowers followers;
    private final AuditRetentionGuard guard;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @Override
    public List<ManagedStore> stores() {
        return List.of(this);
    }

    @Override
    public StoreDef def() {
        return DEF;
    }

    @Override
    public StoreUsage usage() {
        return LifecycleSql.usage(jdbc, DEF.tables());
    }

    @Override
    public PurgeEstimate preview(Instant cutoff) {
        long delivered = delivered(destinations.all());
        long rows = StatementTimeout.inLongTransaction(
                jdbc, () -> chain.countOldest(cutoff, delivered, guard.waitsSince()));
        StoreUsage usage = usage();
        return new PurgeEstimate(rows, usage.rows() > 0 ? rows * (usage.bytes() / usage.rows()) : 0);
    }

    @Override
    public long purgeBatch(Instant cutoff, int limit) {
        Instant waitsSince = guard.waitsSince();
        Integer removed = transactions.execute(_ -> {
            chain.lock();
            List<AuditDestination> behind = destinations.lockCursors();
            long delivered = delivered(behind);
            List<ChainEntry> gone = chain.removeOldest(
                    cutoff,
                    limit,
                    clock.instant(),
                    entry -> entry.seq() > delivered && !entry.ts().isBefore(waitsSince));
            behind.forEach(destination -> tell(destination, gone));
            return gone.size();
        });
        return removed == null ? 0 : removed;
    }

    /** The newest entry that every destination has. */
    private static long delivered(List<AuditDestination> destinations) {
        return destinations.stream().mapToLong(AuditDestination::cursor).min().orElse(Long.MAX_VALUE);
    }

    private void tell(AuditDestination destination, List<ChainEntry> gone) {
        String follower = AuditFollowers.part(AuditExportModule.ID, destination.id());
        AuditPosition from = followers.position(follower).orElse(AuditPosition.START);
        List<Instant> lost = gone.stream()
                .filter(e -> e.seq() > destination.cursor())
                .filter(e -> e.position() == null || e.position().compareTo(from) > 0)
                .map(ChainEntry::ts)
                .sorted()
                .toList();
        if (!lost.isEmpty()) {
            followers.lost(follower, new AuditGap(lost.size(), lost.getFirst(), lost.getLast()));
        } else if (!gone.isEmpty()
                && gone.getFirst().seq() <= destination.cursor() + 1
                && gone.getLast().seq() > destination.cursor()) {
            // Written before it was added. Left as it is, it would look as if it had lost them.
            destinations.pass(
                    destination.id(), destination.cursor(), gone.getLast().seq());
        }
    }
}
