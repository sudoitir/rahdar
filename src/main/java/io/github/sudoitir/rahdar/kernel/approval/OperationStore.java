package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.nio.charset.StandardCharsets;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code operation_run} table, and the operations as a reader sees them: every run, and every held request, which
 * share an id when a request ran. Each write commits on its own, whatever transaction the caller is in.
 */
@Component
class OperationStore {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<Map<String, String>> APPROVAL = new TypeReference<>() {};

    /** An event is written by the instance's clock and the run by the database's, so they may differ a little. */
    private static final String JOINED = """
            FROM operation_run r
            JOIN audit_event e ON e.operation_id = r.id
             AND e.ts >= r.started_at - interval '5 minutes'
             AND e.ts <= coalesce(r.ended_at, now()) + interval '5 minutes'
            WHERE r.id = """;

    private static final String EVENTS = JOINED + "?";

    /** A request that ran shows how its run stands; one that did not, how the request does. */
    private static final String HELD = """
            SELECT h.id, h.type, h.type_version, h.summary, h.auth_kind, h.requester_username AS username, h.token_name,
                   h.requester_id AS user_id, h.token_id, h.cluster_id, h.requested_at AS asked_at,
                   CASE WHEN r.id IS NULL THEN h.finished_at ELSE r.ended_at END AS ended_at,
                   coalesce(r.state, CASE h.state WHEN 'EXECUTING' THEN 'RUNNING' ELSE h.state END) AS state,
                   r.affected_count, coalesce(r.error, CASE WHEN h.state IN ('FAILED', 'REFUSED', 'OUTCOME_UNKNOWN',
                   'CANCELLED', 'EXPIRED') THEN h.outcome_detail END) AS error, h.display, r.approval, r.way_back,
                   coalesce(r.also_cluster_ids, h.also_cluster_ids) AS also_cluster_ids, true AS held
            FROM held_operation h LEFT JOIN operation_run r ON r.id = h.id""";

    private static final String RUN = """
            SELECT r.id, r.type, r.type_version, r.summary, r.origin AS auth_kind, r.username, r.token_name, r.user_id,
                   r.token_id, r.cluster_id, r.started_at AS asked_at, r.ended_at, r.state, r.affected_count, r.error, r.display,
                   r.approval, r.way_back, r.also_cluster_ids, false AS held
            FROM operation_run r""";

    private static final String NOT_HELD = "NOT EXISTS (SELECT 1 FROM held_operation h WHERE h.id = r.id)";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate own;

    OperationStore(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.own = new TransactionTemplate(transactions);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    record NewRun(
            UUID id,
            String type,
            int typeVersion,
            OperationOrigin origin,
            UUID userId,
            String username,
            UUID tokenId,
            String tokenName,
            String summary,
            List<DisplayRow> display,
            Map<String, String> approval,
            UUID clusterId,
            UUID environmentId,
            UUID replicaId,
            Kind kind) {}

    /**
     * What a run is judged by when a policy is tried on it.
     *
     * @param traits {@code null} when the operation could not say
     * @param effect what it was expected to do; {@code null} while nothing decides about changes, as nobody asks then
     * @param alsoClusterIds the other clusters it acts on; {@code null} when they are not known
     */
    record Kind(Set<Trait> traits, Effect effect, Collection<UUID> alsoClusterIds) {}

    /**
     * A change somebody asked for, whether or not it was held or ran.
     *
     * @param traits {@code null} when they were not recorded
     * @param effect {@code null} when it was not recorded; it has no state key
     * @param alsoClusterIds the other clusters it acts on; {@code null} when they were not recorded
     * @param held how its request stands; {@code null} for a change that ran at once
     */
    record Asked(
            UUID id,
            String type,
            Set<Trait> traits,
            Effect effect,
            UUID clusterId,
            UUID environmentId,
            List<UUID> alsoClusterIds,
            String summary,
            UUID userId,
            UUID tokenId,
            Instant at,
            String username,
            Waited held) {}

    /**
     * A change that waited.
     *
     * @param decidedAt {@code null} while nobody has decided
     * @param policyIds the policies that held it, as {@code PolicyRefs} writes them
     */
    record Waited(HeldState state, Instant decidedAt, List<String> policyIds) {}

    /** The requests that wait now, and when the oldest was asked for; null when none waits. */
    record Open(int count, Instant oldest) {}

    /** A run that has not ended, and for how long it has been running. */
    record Running(UUID id, UUID replicaId, Duration age) {}

    /**
     * Where an operation wrote audit events.
     *
     * @param clusterId null for those of no cluster
     * @param sameError whether one of them ended with the very error the operation did
     */
    record Place(UUID clusterId, int steps, boolean sameError) {}

    /**
     * An operation as its page and the list read it.
     *
     * @param alsoClusterIds the other clusters it says it acts on; {@code null} when they were not recorded
     */
    record Row(
            UUID id,
            String type,
            int typeVersion,
            String summary,
            OperationOrigin origin,
            String username,
            String tokenName,
            UUID userId,
            UUID tokenId,
            UUID clusterId,
            Instant askedAt,
            Instant endedAt,
            OperationState state,
            Long affected,
            String error,
            List<DisplayRow> display,
            Map<String, String> approval,
            WayBackRow wayBack,
            List<UUID> alsoClusterIds,
            boolean held) {}

    /** The operation that puts back what this one changed; no type when nothing can be. */
    record WayBackRow(String type, Map<String, Object> input, String note) {}

    /** One audit event of an operation, as its page lists it. */
    record Step(
            long id,
            Instant at,
            String action,
            String targetType,
            String targetName,
            UUID clusterId,
            String outcome,
            Long affected,
            String error) {}

    /**
     * Whose operations a list shows: the reader's own, and unless {@code ownOnly} everyone's they may read.
     *
     * @param tokenId the API token the reader came in with, which owns only what was done with it; null for a session
     * @param clusters the clusters whose operations are readable
     * @param installation whether those of no existing cluster are readable too
     */
    record Readable(UUID userId, UUID tokenId, boolean ownOnly, Collection<UUID> clusters, boolean installation) {}

    /** What a list is narrowed to; null and empty mean everything. */
    record Filter(UUID clusterId, String type, Collection<OperationState> states) {}

    // ---- writing -----------------------------------------------------------------------------------

    void insert(NewRun run) {
        own.executeWithoutResult(status -> jdbc.update(
                """
                INSERT INTO operation_run (id, type, type_version, origin, user_id, username, token_id, token_name, summary, display,
                    approval, cluster_id, environment_id, replica_id, traits, effect_count, effect_unit, also_cluster_ids)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb, ?, ?, ?, ?::text[], ?, ?, ?::uuid[])""",
                run.id(),
                run.type(),
                run.typeVersion(),
                run.origin().name(),
                run.userId(),
                run.username(),
                run.tokenId(),
                run.tokenName(),
                run.summary(),
                JSON.writeValueAsString(run.display()),
                run.approval() == null ? null : JSON.writeValueAsString(run.approval()),
                run.clusterId(),
                run.environmentId(),
                run.replicaId(),
                run.kind().traits() == null
                        ? null
                        : array(run.kind().traits().stream().sorted().toList()),
                run.kind().effect() == null ? null : run.kind().effect().count(),
                run.kind().effect() == null ? null : run.kind().effect().unit(),
                run.kind().alsoClusterIds() == null ? null : array(run.kind().alsoClusterIds())));
    }

    /** How many bytes the input is as it is stored. */
    static int sizeOf(Record input) {
        return JSON.writeValueAsString(input).getBytes(StandardCharsets.UTF_8).length;
    }

    static Map<String, Object> wayBack(String type, Record input, String note) {
        Map<String, Object> wayBack = new LinkedHashMap<>();
        wayBack.put("type", type);
        wayBack.put("input", input);
        wayBack.put("note", note);
        return wayBack;
    }

    void wayBack(UUID id, Map<String, Object> wayBack) {
        own.executeWithoutResult(status -> jdbc.update(
                "UPDATE operation_run SET way_back = ?::jsonb WHERE id = ?", JSON.writeValueAsString(wayBack), id));
    }

    /** Records how it ended. An unknown outcome may still become known; any other is final. */
    void end(UUID id, OperationOutcome outcome) {
        own.executeWithoutResult(status -> jdbc.update(
                "UPDATE operation_run SET state = ?, affected_count = ?, error = ?, ended_at = coalesce(ended_at, now())"
                        + " WHERE id = ? AND state IN ('RUNNING', 'OUTCOME_UNKNOWN')",
                outcome.state().name(),
                outcome.affected(),
                outcome.error(),
                id));
    }

    // ---- reading -----------------------------------------------------------------------------------

    List<OperationOutcome.Event> events(UUID id) {
        return jdbc.query(
                "SELECT e.id, e.parent_id, e.outcome, e.affected_count, e.error " + EVENTS + " ORDER BY e.id",
                (rs, i) -> new OperationOutcome.Event(
                        rs.getLong("id"),
                        rs.getObject("parent_id", Long.class),
                        rs.getString("outcome"),
                        rs.getObject("affected_count", Long.class),
                        rs.getString("error")),
                id);
    }

    /** Where each of these operations wrote audit events; one that wrote none is left out. */
    Map<UUID, List<Place>> places(Collection<UUID> ids) {
        Map<UUID, List<Place>> found = new HashMap<>();
        jdbc.query(
                "SELECT r.id, e.cluster_id, count(*) AS steps, coalesce(bool_or(e.error = r.error), false) AS same_error "
                        + JOINED + "ANY (?::uuid[]) GROUP BY r.id, e.cluster_id",
                rs -> {
                    found.computeIfAbsent(rs.getObject("id", UUID.class), id -> new ArrayList<>())
                            .add(new Place(
                                    rs.getObject("cluster_id", UUID.class),
                                    rs.getInt("steps"),
                                    rs.getBoolean("same_error")));
                },
                array(ids));
        return found;
    }

    /** The first steps, without those of {@code hidden} clusters; null in it hides those of no cluster. */
    List<Step> steps(UUID id, Collection<UUID> hidden, int limit) {
        return jdbc.query(
                "SELECT e.id, e.ts, e.action, e.target_type, e.target_name, e.cluster_id, e.outcome, e.affected_count,"
                        + " e.error " + EVENTS
                        + " AND CASE WHEN e.cluster_id IS NULL THEN NOT ? ELSE e.cluster_id <> ALL (?::uuid[]) END"
                        + " ORDER BY e.id LIMIT ?",
                (rs, i) -> new Step(
                        rs.getLong("id"),
                        instant(rs, "ts"),
                        rs.getString("action"),
                        rs.getString("target_type"),
                        rs.getString("target_name"),
                        rs.getObject("cluster_id", UUID.class),
                        rs.getString("outcome"),
                        rs.getObject("affected_count", Long.class),
                        rs.getString("error")),
                id,
                hidden.stream().anyMatch(Objects::isNull),
                array(hidden.stream().filter(Objects::nonNull).toList()),
                limit);
    }

    /** Up to a hundred runs that have been running for longer than {@code atLeast}, the oldest first. */
    List<Running> running(Duration atLeast) {
        return jdbc.query(
                "SELECT id, replica_id, extract(epoch FROM now() - started_at)::bigint AS age FROM operation_run"
                        + " WHERE state = 'RUNNING' AND started_at < now() - make_interval(secs => ?)"
                        + " ORDER BY started_at LIMIT 100",
                (rs, i) -> new Running(
                        rs.getObject("id", UUID.class),
                        rs.getObject("replica_id", UUID.class),
                        Duration.ofSeconds(rs.getLong("age"))),
                atLeast.toSeconds());
    }

    Optional<Row> get(UUID id) {
        List<Row> held = jdbc.query(HELD + " WHERE h.id = ?", this::row, id);
        return (held.isEmpty() ? jdbc.query(RUN + " WHERE r.id = ?", this::row, id) : held)
                .stream().findFirst();
    }

    /**
     * What {@link #asked(int, int)} reads. Ids are ordered by time, so each half reads the end of its primary key. The
     * first id of the days is a subselect on purpose: {@code uuidv7()} is volatile, and compared with it directly every id
     * down to the oldest would be read and thrown away. A subselect is worked out once and bounds the index.
     */
    static final String ASKED = """
                (SELECT h.id, h.type, h.traits, (h.effect ->> 'count')::bigint AS effect_count,
                        h.effect ->> 'unit' AS effect_unit, h.cluster_id, h.environment_id, h.also_cluster_ids, h.summary,
                        h.requester_id AS user_id, h.token_id, h.requested_at AS at, h.requester_username AS username,
                        h.state AS held_state, h.decided_at, h.policy ->> 'id' AS policy_ids
                 FROM held_operation h
                 WHERE h.id >= (SELECT uuidv7(make_interval(days => ?))) ORDER BY h.id DESC LIMIT ?)
                UNION ALL
                (SELECT r.id, r.type, r.traits, r.effect_count, r.effect_unit, r.cluster_id, r.environment_id,
                        r.also_cluster_ids, r.summary, r.user_id, r.token_id, r.started_at AS at, r.username, NULL, NULL,
                        NULL
                 FROM operation_run r
                 WHERE r.id >= (SELECT uuidv7(make_interval(days => ?))) AND r.origin <> 'SYSTEM' AND NOT EXISTS
                       (SELECT 1 FROM held_operation h WHERE h.id = r.id
                               AND h.id >= (SELECT uuidv7(make_interval(days => ?))))
                 ORDER BY r.id DESC LIMIT ?)
                ORDER BY id DESC LIMIT ?""";

    /**
     * The changes people asked for in the last {@code days}, newest first and at most {@code limit}. What ran without a
     * person is left out: nobody could have approved it.
     */
    List<Asked> asked(int days, int limit) {
        return jdbc.query(ASKED, OperationStore::asked, -days, limit, -days, -days, limit, limit);
    }

    /** When the first change that is still recorded was asked for. */
    Optional<Instant> firstAsked() {
        return Optional.ofNullable(jdbc.queryForObject("""
                SELECT least((SELECT requested_at FROM held_operation ORDER BY id LIMIT 1),
                             (SELECT started_at FROM operation_run ORDER BY id LIMIT 1))""", OffsetDateTime.class))
                .map(OffsetDateTime::toInstant);
    }

    /** What {@link #open()} reads: a partial index holds the requests that wait, by when they expire. */
    static final String OPEN = "SELECT count(*) AS waiting, min(requested_at) AS oldest FROM held_operation"
            + " WHERE state = 'HELD' AND expires_at > now()";

    Open open() {
        return jdbc.queryForObject(OPEN, (rs, i) -> new Open(rs.getInt("waiting"), instant(rs, "oldest")));
    }

    private static Asked asked(ResultSet rs, int i) throws SQLException {
        Array traits = rs.getArray("traits");
        Array also = rs.getArray("also_cluster_ids");
        String unit = rs.getString("effect_unit");
        String state = rs.getString("held_state");
        return new Asked(
                rs.getObject("id", UUID.class),
                rs.getString("type"),
                traits == null
                        ? null
                        : Arrays.stream((String[]) traits.getArray())
                                .map(Trait::valueOf)
                                .collect(Collectors.toSet()),
                unit == null ? null : new Effect(rs.getLong("effect_count"), unit, "", null),
                rs.getObject("cluster_id", UUID.class),
                rs.getObject("environment_id", UUID.class),
                also == null ? null : List.of((UUID[]) also.getArray()),
                StoredRequest.text(rs.getString("summary")),
                rs.getObject("user_id", UUID.class),
                rs.getObject("token_id", UUID.class),
                instant(rs, "at"),
                rs.getString("username"),
                state == null
                        ? null
                        : new Waited(
                                HeldState.valueOf(state),
                                instant(rs, "decided_at"),
                                List.of(rs.getString("policy_ids").split(","))));
    }

    /** Newest first, those asked before {@code before} (an id) when it is given. */
    List<Row> list(Readable readable, Filter filter, UUID before, int limit) {
        List<Object> args = new ArrayList<>();
        String held = HELD + " WHERE true" + where("h", "h.requester_id", readable, filter, before, args)
                + " ORDER BY h.id DESC";
        String runs = RUN + " WHERE " + NOT_HELD + where("r", "r.user_id", readable, filter, before, args)
                + " ORDER BY r.id DESC";
        String states = "";
        if (filter.states() != null && !filter.states().isEmpty()) {
            states = " WHERE state = ANY (?::text[])";
            args.add(array(filter.states().stream().map(Enum::name).toList()));
        } else {
            // Each half needs no more than the page when nothing is filtered after they are joined.
            held += " LIMIT " + limit;
            runs += " LIMIT " + limit;
        }
        args.add(limit);
        return jdbc.query(
                "SELECT * FROM ((" + held + ") UNION ALL (" + runs + ")) o" + states + " ORDER BY id DESC LIMIT ?",
                this::row,
                args.toArray());
    }

    private static String where(
            String table, String owner, Readable readable, Filter filter, UUID before, List<Object> args) {
        StringBuilder sql = new StringBuilder();
        String cluster = table + ".cluster_id";
        String own = owner + " = ?" + (readable.tokenId() == null ? "" : " AND " + table + ".token_id = ?");
        sql.append(" AND ((").append(own).append(")");
        args.add(readable.userId());
        if (readable.tokenId() != null) {
            args.add(readable.tokenId());
        }
        if (!readable.ownOnly()) {
            sql.append(" OR ").append(cluster).append(" = ANY (?::uuid[])");
            args.add(array(readable.clusters()));
            if (readable.installation()) {
                sql.append(" OR ")
                        .append(cluster)
                        .append(" IS NULL OR NOT EXISTS (SELECT 1 FROM any_cluster c WHERE c.id = ")
                        .append(cluster)
                        .append(")");
            }
        }
        sql.append(")");
        if (filter.clusterId() != null) {
            sql.append(" AND ").append(cluster).append(" = ?");
            args.add(filter.clusterId());
        }
        if (filter.type() != null) {
            sql.append(" AND ").append(table).append(".type = ?");
            args.add(filter.type());
        }
        if (before != null) {
            sql.append(" AND ").append(table).append(".id < ?");
            args.add(before);
        }
        return sql.toString();
    }

    private static String array(Collection<?> values) {
        return values.stream().map(String::valueOf).collect(Collectors.joining(",", "{", "}"));
    }

    /** Every cluster there is, to ask which of them the reader may read. */
    List<UUID> clusters() {
        return jdbc.queryForList("SELECT id FROM any_cluster", UUID.class);
    }

    private Row row(ResultSet rs, int i) throws SQLException {
        String approval = rs.getString("approval");
        String wayBack = rs.getString("way_back");
        Array also = rs.getArray("also_cluster_ids");
        return new Row(
                rs.getObject("id", UUID.class),
                rs.getString("type"),
                rs.getInt("type_version"),
                StoredRequest.text(rs.getString("summary")),
                origin(rs.getString("auth_kind")),
                rs.getString("username"),
                rs.getString("token_name"),
                rs.getObject("user_id", UUID.class),
                rs.getObject("token_id", UUID.class),
                rs.getObject("cluster_id", UUID.class),
                instant(rs, "asked_at"),
                instant(rs, "ended_at"),
                OperationState.valueOf(rs.getString("state")),
                rs.getObject("affected_count", Long.class),
                StoredRequest.text(rs.getString("error")),
                StoredRequest.rows(rs.getString("type"), rs.getString("display")),
                approval == null ? null : JSON.readValue(approval, APPROVAL),
                wayBack == null ? null : JSON.readValue(wayBack, WayBackRow.class),
                also == null ? null : List.of((UUID[]) also.getArray()),
                rs.getBoolean("held"));
    }

    /** A run keeps its origin; a held request keeps how its requester signed in, which says the same. */
    private static OperationOrigin origin(String stored) {
        return switch (stored) {
            case "SESSION" -> OperationOrigin.CONSOLE;
            case "TOKEN" -> OperationOrigin.API;
            default -> OperationOrigin.valueOf(stored);
        };
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime at = rs.getObject(column, OffsetDateTime.class);
        return at == null ? null : at.toInstant();
    }
}
