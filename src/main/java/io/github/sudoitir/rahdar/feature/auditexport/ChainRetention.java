package io.github.sudoitir.rahdar.feature.auditexport;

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
 */
@Component
@RequiredArgsConstructor
class ChainRetention implements ManagedStore, HousekeepingContributor {

    static final String ID = "audit-chain";

    /** An entry is kept for at least this long. */
    static final Duration LEAST = Duration.ofDays(7);

    private static final StoreDef DEF = new StoreDef(
            ID,
            "Audit chain",
            List.of("audit_chain_entry"),
            StoreDef.QuotaUnit.ROWS,
            Duration.ofDays(90),
            LEAST,
            null);

    private final JdbcTemplate jdbc;
    private final ChainStore chain;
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
        long rows = StatementTimeout.inLongTransaction(jdbc, () -> chain.countOldest(cutoff));
        StoreUsage usage = usage();
        return new PurgeEstimate(rows, usage.rows() > 0 ? rows * (usage.bytes() / usage.rows()) : 0);
    }

    @Override
    public long purgeBatch(Instant cutoff, int limit) {
        Long removed = transactions.execute(_ -> chain.removeOldest(cutoff, limit, clock.instant()));
        return removed == null ? 0 : removed;
    }
}
