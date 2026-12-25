package io.github.sudoitir.rahdar.kernel.replica;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Gives each row of a table one owner among the replicas (ADR-0152, design D2): the ready replica with the highest
 * rendezvous hash of (row, replica), so owners spread over the replicas and a join or a leave moves only the rows that
 * must move. The owner holds a row of the lease table.
 *
 * <p>A thread of its own, not the job pool (a starved pool must not make a replica lose what it owns), runs one
 * transaction every {@code rahdar.ha.heartbeat}, all on database time: it renews the leases it holds, expires those whose
 * rendezvous owner is another ready replica, and takes leases that are missing or expired and that it should own, or that
 * nobody has taken for one more ttl, which covers an owner that is gone and a replica that never ticks. A
 * {@link ReplicaSignal} of the ring's kind, sent when a replica drains, a row is added or leases are handed over, runs a
 * tick at once.
 *
 * <p>{@link #owns} is the gate duties use. It also fences: a replica that has not renewed for {@code ttl - ttl/3} (10 s
 * by default, on the monotonic clock) stops claiming ownership before its lease can be taken.
 *
 * <p>The callbacks run on the ring's thread when the set changes; one that blocks must hand its work off.
 */
// ponytail: no fencing tokens. A pause longer than the fence margin (a long GC, a frozen VM) can let
// the old owner finish one duplicate pass after a peer took over; tokens on every broker write would
// close that, and the work is idempotent enough that one extra pass is cheaper.
@Slf4j
public final class LeaseRing {

    /**
     * What a ring shares out. The table names go into SQL as they are, so they are constants of the code.
     *
     * @param rows the table whose rows are owned, with {@code id} and {@code created_at}
     * @param leases its lease table: {@code expires_at}, {@code replica_id} and {@code cluster_id}, the primary key
     * @param signal the kind of the {@link ReplicaSignal} that asks every replica for a tick
     */
    public record Table(String rows, String leases, String signal) {

        private static final Pattern NAME = Pattern.compile("[a-z][a-z_]*");

        public Table {
            if (!NAME.matcher(rows).matches() || !NAME.matcher(leases).matches()) {
                throw new IllegalArgumentException("Not a table name: " + rows + ", " + leases);
            }
        }
    }

    /** Which of the ready replicas may own a row, asked once a tick. One that may not gives up what it holds. */
    @FunctionalInterface
    public interface Candidates {
        Function<UUID, Set<UUID>> among(Set<UUID> ready);
    }

    private static final Duration DEBOUNCE = Duration.ofMillis(100);
    private static final Duration NOT_READY_POLL = Duration.ofMillis(250);

    private final Table table;
    private final ReplicaSignal wakeAll;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ReplicaRegistry replicas;
    private final RahdarBus bus;
    private final HaProperties ha;
    private final Candidates candidates;
    private final Consumer<UUID> acquired;
    private final Consumer<UUID> released;

    /** Permits are wake-ups asked for since the last tick; the tick drains them all, so they never pile up. */
    private final Semaphore wake = new Semaphore(0);

    private final AtomicReference<Set<UUID>> owned = new AtomicReference<>(Set.of());
    private volatile long renewedAt = System.nanoTime();
    private final AtomicReference<Thread> thread = new AtomicReference<>();

    public LeaseRing(
            Table table,
            JdbcTemplate jdbc,
            PlatformTransactionManager transactions,
            ReplicaRegistry replicas,
            RahdarBus bus,
            HaProperties ha,
            Candidates candidates,
            Consumer<UUID> acquired,
            Consumer<UUID> released) {
        this.table = table;
        this.wakeAll = new ReplicaSignal(table.signal(), null);
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactions);
        this.replicas = replicas;
        this.bus = bus;
        this.ha = ha;
        this.candidates = candidates;
        this.acquired = acquired;
        this.released = released;
    }

    /** Whether this replica owns the row now: it holds the lease and renewed it recently. */
    public boolean owns(UUID id) {
        return fresh() && owned.get().contains(id);
    }

    /** The rows {@link #owns} is true for. */
    public Set<UUID> owned() {
        return fresh() ? owned.get() : Set.of();
    }

    private boolean fresh() {
        return System.nanoTime() - renewedAt
                < ha.ttl().minus(ha.ttl().dividedBy(3)).toNanos();
    }

    /** The owner among {@code candidates}: the highest score, the larger id on a tie. */
    public static UUID ownerOf(UUID id, Set<UUID> candidates) {
        UUID best = null;
        long bestScore = 0;
        for (UUID replica : candidates) {
            long score = score(id, replica);
            if (best == null || score > bestScore || (score == bestScore && replica.compareTo(best) > 0)) {
                best = replica;
                bestScore = score;
            }
        }
        return best;
    }

    private static long score(UUID id, UUID replica) {
        long h = mix(id.getMostSignificantBits() ^ mix(replica.getMostSignificantBits()));
        h = mix(h ^ id.getLeastSignificantBits());
        return mix(h ^ replica.getLeastSignificantBits());
    }

    /** The splitmix64 finalizer. */
    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    // ---- the tick ----------------------------------------------------------------------------------

    private record Row(UUID id, boolean mine, boolean expired, boolean orphaned) {}

    /** One renew, release and acquire pass. Does nothing unless this replica is ready. */
    public synchronized void tick() {
        if (replicas.state() != ReplicaRegistry.State.READY) {
            return;
        }
        long started = System.nanoTime();
        try {
            Set<UUID> now = tx.execute(_ -> rebalance());
            renewedAt = started;
            apply(now);
        } catch (RuntimeException e) {
            log.warn("The ownership tick of {} failed: {}", table.rows(), e.toString());
            if (!fresh()) {
                apply(Set.of());
            }
        }
    }

    private Set<UUID> rebalance() {
        UUID me = replicas.id();
        double ttl = ha.ttl().toMillis() / 1000.0;
        Set<UUID> ready = new HashSet<>();
        ready.add(me);
        replicas.live().stream()
                .filter(r -> r.state() == ReplicaRegistry.State.READY)
                .forEach(r -> ready.add(r.id()));

        List<Row> rows = jdbc.query(
                """
                SELECT c.id, coalesce(l.replica_id = ? AND l.expires_at > now(), false) AS mine,
                       coalesce(l.expires_at <= now(), true) AS expired,
                       coalesce(l.expires_at, c.created_at) <= now() - make_interval(secs => ?) AS orphaned
                FROM %s c LEFT JOIN %s l ON l.cluster_id = c.id
                """.formatted(table.rows(), table.leases()),
                (rs, _) -> new Row(
                        rs.getObject("id", UUID.class),
                        rs.getBoolean("mine"),
                        rs.getBoolean("expired"),
                        rs.getBoolean("orphaned")),
                me,
                ttl);

        // Decided before anything is written, so that each lease is written once: a second write in one transaction
        // makes
        // PostgreSQL check the foreign key, which locks the row and deadlocks with whoever is deleting it.
        Function<UUID, Set<UUID>> able = candidates.among(ready);
        List<UUID> kept = new ArrayList<>();
        List<UUID> handedOver = new ArrayList<>();
        List<UUID> wanted = new ArrayList<>();
        for (Row row : rows) {
            Set<UUID> those = able.apply(row.id());
            boolean desired = me.equals(ownerOf(row.id(), those));
            if (row.mine()) {
                (desired ? kept : handedOver).add(row.id());
            } else if (row.expired() && (desired || (row.orphaned() && those.contains(me)))) {
                wanted.add(row.id());
            }
        }
        Set<UUID> result = new HashSet<>(
                jdbc.queryForList("""
                UPDATE %s SET expires_at = now() + make_interval(secs => ?)
                WHERE replica_id = ? AND expires_at > now() AND cluster_id = ANY (?) RETURNING cluster_id
                """.formatted(table.leases()), UUID.class, ttl, me, kept.toArray(UUID[]::new)));
        wanted.stream().filter(id -> acquire(id, me, ttl)).forEach(result::add);
        handedOver.forEach(id -> jdbc.update(
                "UPDATE " + table.leases() + " SET expires_at = now() WHERE cluster_id = ? AND replica_id = ?",
                id,
                me));
        if (!handedOver.isEmpty()) {
            bus.publish(wakeAll);
        }
        return result;
    }

    /** Whether the lease is now this replica's; losing the race to another replica is not an error. */
    private boolean acquire(UUID id, UUID me, double ttl) {
        return jdbc.update("""
                        INSERT INTO %1$s AS held (expires_at, replica_id, cluster_id)
                        SELECT now() + make_interval(secs => ?), ?, id FROM %2$s WHERE id = ?
                        ON CONFLICT (cluster_id) DO UPDATE
                        SET expires_at = EXCLUDED.expires_at, replica_id = EXCLUDED.replica_id
                        WHERE held.expires_at <= now()
                        """.formatted(table.leases(), table.rows()), ttl, me, id) > 0;
    }

    private void apply(Set<UUID> now) {
        Set<UUID> before = owned.getAndSet(Set.copyOf(now));
        before.stream().filter(id -> !now.contains(id)).forEach(id -> tell(released, id));
        now.stream().filter(id -> !before.contains(id)).forEach(id -> tell(acquired, id));
    }

    private void tell(Consumer<UUID> listener, UUID id) {
        try {
            listener.accept(id);
        } catch (RuntimeException e) {
            log.warn("A listener to the owner of {} in {} failed: {}", id, table.rows(), e.toString());
        }
    }

    // ---- hand-over ---------------------------------------------------------------------------------

    /** For {@link DrainStarted}: gives everything up at once, so a peer takes it within a tick. */
    public synchronized void release() {
        try {
            tx.executeWithoutResult(_ -> {
                jdbc.update("UPDATE " + table.leases() + " SET expires_at = now() WHERE replica_id = ?", replicas.id());
                bus.publish(wakeAll);
            });
        } catch (RuntimeException e) {
            log.warn("Could not release {} of replica {}: {}", table.leases(), replicas.id(), e.toString());
        }
        apply(Set.of());
    }

    /** For every {@link ReplicaSignal}: one of this ring's kind wakes the tick. */
    public void onSignal(ReplicaSignal signal) {
        if (table.signal().equals(signal.kind())) {
            wake.release();
        }
    }

    /** Wakes every replica's tick, this one's included, as when a row was added: the one that should own it takes it. */
    public void announce() {
        try {
            bus.publish(wakeAll);
        } catch (RuntimeException e) {
            log.warn("Could not ask the replicas to rebalance {}: {}", table.rows(), e.toString());
        }
    }

    // ---- lifecycle ---------------------------------------------------------------------------------

    public void start() {
        if (thread.get() != null) {
            return;
        }
        Thread t = new Thread(this::run, "rahdar-" + table.rows().replace('_', '-') + "-ownership");
        t.setDaemon(true);
        thread.set(t);
        t.start();
    }

    public void stop() {
        Thread t = thread.getAndSet(null);
        if (t != null) {
            t.interrupt();
            try {
                t.join(Duration.ofSeconds(2));
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public boolean isRunning() {
        return thread.get() != null;
    }

    private void run() {
        boolean ready = false;
        while (thread.get() == Thread.currentThread()) {
            if (!ready && replicas.state() == ReplicaRegistry.State.READY) {
                ready = true;
                // Just joined: the others hand over this replica's share now rather than on their next tick.
                announce();
            }
            tick();
            try {
                // Until ready, look often, so a replica takes up its duties as soon as it can serve.
                long wait = ready ? ha.heartbeat().toMillis() : NOT_READY_POLL.toMillis();
                if (wake.tryAcquire(wait, TimeUnit.MILLISECONDS)) {
                    Thread.sleep(DEBOUNCE);
                    wake.drainPermits();
                }
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
