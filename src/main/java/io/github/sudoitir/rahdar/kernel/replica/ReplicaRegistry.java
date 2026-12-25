package io.github.sudoitir.rahdar.kernel.replica;

import io.github.sudoitir.rahdar.kernel.core.ShutdownPhases;
import java.io.IOException;
import java.net.InetAddress;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * This process as one replica of the installation (ADR-0152). It mints an identity, records itself
 * in {@code rahdar_replica}, and a dedicated platform thread renews a heartbeat taken from database
 * time, so clock skew between replicas does not matter. The thread is not on the job pool: a
 * starved pool must not make a healthy replica look dead.
 *
 * <p>The state lives in memory and the heartbeat writes it, so a transition whose own write failed
 * reaches the table with the next beat. A replica that ends without {@link #markStopped} has no
 * {@code stopped_at}, and once its heartbeat is older than the ttl it is a crash.
 */
@Component
@Slf4j
public class ReplicaRegistry implements SmartLifecycle {

    public enum State {
        STARTING,
        READY,
        DRAINING,
        STOPPED;

        String column() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** One row of the registry. */
    public record Replica(UUID id, String host, String version, State state, Instant startedAt, Instant heartbeatAt) {}

    /**
     * A replica as the health view shows it: how long ago it last checked in, by database time, and
     * whether it is gone (it never recorded a stop, and its heartbeat is older than the ttl).
     */
    public record Seen(Replica replica, long heartbeatAgeMillis, boolean gone) {}

    /** This release holds changes for the approval policies, and keeps what they held (ADR-0298). */
    public static final String APPROVAL_POLICIES = "approval-policies";

    /** This release deletes no audit record that a legal hold covers (ADR-0305). */
    public static final String LEGAL_HOLDS = "legal-holds";

    /** This release sends the audit chain to its destinations (ADR-0307). */
    public static final String AUDIT_DESTINATIONS = "audit-destinations";

    /** This release goes on with the audit records of a plugin (ADR-0308). */
    public static final String AUDIT_HAND_OVER = "audit-hand-over";

    /** This release never takes a service account for a person who approves, administers or reads a notice. */
    public static final String SERVICE_ACCOUNTS = "service-accounts";

    /** This release reads a plugin manifest with {@code schemaVersion} 2. */
    public static final String PLUGIN_MANIFEST_2 = "plugin-manifest-2";

    /** This release looks after the clusters of the kinds that plugins add. */
    public static final String PLUGIN_CLUSTERS = "plugin-clusters";

    /**
     * What this release does that an installation may not start to rely on while a replica of an older one runs. Each
     * replica records it, and a release that does not know the column records nothing, which says that it does none of
     * it. Names are only added.
     */
    private static final List<String> CAPABILITIES = List.of(
            APPROVAL_POLICIES,
            LEGAL_HOLDS,
            AUDIT_DESTINATIONS,
            AUDIT_HAND_OVER,
            SERVICE_ACCOUNTS,
            PLUGIN_MANIFEST_2,
            PLUGIN_CLUSTERS);

    /** Those, and what this replica can do at the moment, such as serve the kinds of a plugin that runs. */
    private final Set<String> capabilities = new ConcurrentSkipListSet<>(CAPABILITIES);

    private final UUID id = UUID.randomUUID();
    private final JdbcTemplate jdbc;
    private final HaProperties ha;
    private final String host = hostName();
    private final String version;

    private volatile State state = State.STARTING;
    private final AtomicReference<Thread> heartbeat = new AtomicReference<>();
    private volatile long lastBeatNanos = System.nanoTime();

    public ReplicaRegistry(JdbcTemplate jdbc, HaProperties ha, ObjectProvider<BuildProperties> build) {
        this.jdbc = jdbc;
        this.ha = ha;
        BuildProperties built = build.getIfAvailable();
        this.version = built == null ? "unknown" : built.getVersion();
    }

    /** This process's identity, minted when it started. */
    public UUID id() {
        return id;
    }

    public State state() {
        return state;
    }

    /**
     * Whether this replica has recorded a heartbeat within the ttl. Once it has not, the other replicas
     * count it gone and take its clusters and runs, so whatever this process executes must stop acting
     * rather than go on claiming a liveness it cannot prove.
     */
    public boolean heartbeatFresh() {
        return System.nanoTime() - lastBeatNanos < ha.ttl().toNanos();
    }

    /** Starting to ready, once the plugin boot sequence has finished. Anything else is left alone. */
    public void markReady() {
        transition(State.READY, State.STARTING);
    }

    /** A replica that is shutting down stays up for the load balancer's sake but asks for no more traffic. */
    public void markDraining() {
        transition(State.DRAINING, State.STARTING, State.READY);
    }

    /** Ends the heartbeat and records the clean stop, so this replica is never counted as a crash. */
    public void markStopped() {
        stopHeartbeat();
        state = State.STOPPED;
        try {
            jdbc.update("UPDATE rahdar_replica SET state = 'stopped', stopped_at = now() WHERE id = ?", id);
        } catch (DataAccessException e) {
            log.warn("Could not record that replica {} stopped; it will count as a crash: {}", id, e.getMessage());
        }
    }

    /** The replicas that are starting or ready and whose heartbeat is younger than the ttl. */
    public List<Replica> live() {
        return jdbc.query("""
                SELECT id, host, version, state, started_at, heartbeat_at FROM rahdar_replica
                WHERE stopped_at IS NULL AND state IN ('starting', 'ready')
                  AND heartbeat_at > now() - make_interval(secs => ?)
                ORDER BY started_at, id
                """, (rs, i) -> replica(rs), seconds(ha.ttl()));
    }

    /** How many replicas are ready and have a heartbeat younger than the ttl. */
    public int readyCount() {
        Integer ready = jdbc.queryForObject("""
                SELECT count(*) FROM rahdar_replica
                WHERE stopped_at IS NULL AND state = 'ready'
                  AND heartbeat_at > now() - make_interval(secs => ?)
                """, Integer.class, seconds(ha.ttl()));
        return ready == null ? 0 : ready;
    }

    /** Every replica whose last heartbeat is within {@code window}, including stopped and gone ones, oldest first. */
    public List<Seen> seen(Duration window) {
        return jdbc.query(
                """
                SELECT id, host, version, state, started_at, heartbeat_at,
                       (extract(epoch FROM now() - heartbeat_at) * 1000)::bigint AS age_millis,
                       (stopped_at IS NULL AND heartbeat_at <= now() - make_interval(secs => ?)) AS gone
                FROM rahdar_replica
                WHERE heartbeat_at > now() - make_interval(secs => ?)
                ORDER BY started_at, id
                """,
                (rs, i) -> new Seen(replica(rs), rs.getLong("age_millis"), rs.getBoolean("gone")),
                seconds(ha.ttl()),
                seconds(window));
    }

    private static Replica replica(ResultSet rs) throws SQLException {
        return new Replica(
                rs.getObject("id", UUID.class),
                rs.getString("host"),
                rs.getString("version"),
                State.valueOf(rs.getString("state").toUpperCase(Locale.ROOT)),
                rs.getTimestamp("started_at").toInstant(),
                rs.getTimestamp("heartbeat_at").toInstant());
    }

    /**
     * The replicas that have not stopped and whose heartbeat is younger than the ttl, draining ones
     * included: a draining replica is still finishing the runs it holds. A run whose replica is not here
     * is orphaned. A {@code HashSet}, so a run with no replica (a null) asks {@code contains} safely.
     */
    public Set<UUID> aliveIds() {
        return new HashSet<>(jdbc.queryForList("""
                SELECT id FROM rahdar_replica
                WHERE stopped_at IS NULL AND heartbeat_at > now() - make_interval(secs => ?)
                """, UUID.class, seconds(ha.ttl())));
    }

    /**
     * The replicas whose release does not have {@code capability}, oldest first. They have not stopped and their
     * heartbeat is younger than the ttl; draining ones count, because they still answer requests and run jobs.
     */
    public List<Replica> without(String capability) {
        return jdbc.query("""
                SELECT id, host, version, state, started_at, heartbeat_at FROM rahdar_replica
                WHERE stopped_at IS NULL AND heartbeat_at > now() - make_interval(secs => ?)
                  AND NOT (? = ANY (capabilities))
                ORDER BY started_at, id
                """, (rs, i) -> replica(rs), seconds(ha.ttl()), capability);
    }

    /** Tells the other replicas of something this one can do from now on. A failed write is made up by the heartbeat. */
    public void advertise(String capability) {
        if (capabilities.add(capability)) {
            recordCapabilities();
        }
    }

    /** The opposite of {@link #advertise}. */
    public void withdraw(String capability) {
        if (capabilities.remove(capability)) {
            recordCapabilities();
        }
    }

    private void recordCapabilities() {
        try {
            String written;
            do { // again when it changed meanwhile: the last write has to be the newest
                written = capabilityArray();
                jdbc.update("UPDATE rahdar_replica SET capabilities = ?::text[] WHERE id = ?", written, id);
            } while (!written.equals(capabilityArray()));
        } catch (DataAccessException e) {
            log.warn("Could not record what replica {} can do; the next heartbeat will: {}", id, e.getMessage());
        }
    }

    private String capabilityArray() {
        return "{" + capabilities.stream().map(c -> "\"" + c + "\"").collect(Collectors.joining(",")) + "}";
    }

    /** The live replicas that have {@code capability}. */
    public Set<UUID> having(String capability) {
        return new HashSet<>(jdbc.queryForList("""
                SELECT id FROM rahdar_replica
                WHERE stopped_at IS NULL AND heartbeat_at > now() - make_interval(secs => ?) AND ? = ANY (capabilities)
                """, UUID.class, seconds(ha.ttl()), capability));
    }

    /**
     * Whether a replica of another release runs, as during a rolling upgrade or a move back. It counts like
     * {@link #without}. What only this release thinks of a shared row is not written to it meanwhile.
     */
    public boolean besideAnotherRelease() {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM rahdar_replica
                WHERE stopped_at IS NULL AND heartbeat_at > now() - make_interval(secs => ?) AND version <> ?)
                """, Boolean.class, seconds(ha.ttl()), version));
    }

    /** Replicas that ended without recording a stop, whose last heartbeat fell within {@code window}. */
    public long crashesSince(Duration window) {
        Long crashes = jdbc.queryForObject("""
                SELECT count(*) FROM rahdar_replica
                WHERE stopped_at IS NULL
                  AND heartbeat_at < now() - make_interval(secs => ?)
                  AND heartbeat_at > now() - make_interval(secs => ?)
                """, Long.class, seconds(ha.ttl()), seconds(window));
        return crashes == null ? 0 : crashes;
    }

    // ---- lifecycle: registered first on start, recorded stopped last on stop ----------------------

    @Override
    public void start() {
        if (heartbeat.get() != null) {
            return;
        }
        state = State.STARTING;
        lastBeatNanos = System.nanoTime();
        jdbc.update("""
                INSERT INTO rahdar_replica (started_at, heartbeat_at, host, version, state, capabilities, id)
                VALUES (now(), now(), ?, ?, 'starting', ?::text[], ?)
                ON CONFLICT (id) DO UPDATE
                SET started_at = now(), heartbeat_at = now(), stopped_at = NULL, state = 'starting',
                    capabilities = EXCLUDED.capabilities
                """, host, version, capabilityArray(), id);
        Thread thread = new Thread(this::beat, "rahdar-replica-heartbeat");
        thread.setDaemon(true);
        heartbeat.set(thread);
        thread.start();
        log.info("Replica {} on {} registered, version {}", id, host, version);
    }

    @Override
    public void stop() {
        if (heartbeat.get() != null) {
            markStopped();
        }
    }

    @Override
    public boolean isRunning() {
        return heartbeat.get() != null;
    }

    /** Stops last, so the shutdown of everything else is still covered by the heartbeat. */
    @Override
    public int getPhase() {
        return ShutdownPhases.REPLICA;
    }

    private void beat() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(ha.heartbeat());
                String written = capabilityArray();
                jdbc.update(
                        "UPDATE rahdar_replica SET heartbeat_at = now(), state = ?, capabilities = ?::text[]"
                                + " WHERE id = ? AND stopped_at IS NULL",
                        state.column(),
                        written,
                        id);
                lastBeatNanos = System.nanoTime();
                if (!written.equals(capabilityArray())) {
                    recordCapabilities();
                }
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                return;
            } catch (RuntimeException e) {
                log.warn("Replica {} could not record its heartbeat: {}", id, e.getMessage());
            }
        }
    }

    private void stopHeartbeat() {
        Thread thread = heartbeat.getAndSet(null);
        if (thread != null) {
            thread.interrupt();
            try {
                thread.join(Duration.ofSeconds(2));
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void transition(State to, State... from) {
        if (!List.of(from).contains(state)) {
            return;
        }
        state = to;
        try {
            jdbc.update("UPDATE rahdar_replica SET state = ?, heartbeat_at = now() WHERE id = ?", to.column(), id);
            lastBeatNanos = System.nanoTime();
        } catch (DataAccessException e) {
            log.warn("Could not record replica {} as {}; the next heartbeat will: {}", id, to.column(), e.getMessage());
        }
    }

    private static double seconds(Duration duration) {
        return duration.toMillis() / 1000.0;
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (IOException _) {
            return "unknown";
        }
    }
}
