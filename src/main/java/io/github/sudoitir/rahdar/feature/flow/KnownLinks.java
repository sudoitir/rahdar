package io.github.sudoitir.rahdar.feature.flow;

import io.github.sudoitir.rahdar.feature.flow.ApplicationName.By;
import io.github.sudoitir.rahdar.feature.flow.ClientEdges.Kind;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.Route;
import io.github.sudoitir.rahdar.feature.flow.FlowStore.RouteKind;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the estate map remembers of who uses what. A read adds to it and never takes away: a client that is gone keeps
 * the time it was last seen, until the data lifecycle removes it.
 */
@Repository
@RequiredArgsConstructor
class KnownLinks {

    /** The most links between clusters read at once. */
    static final int MAX_LINKS_BETWEEN = 20_000;

    /** The most connections remembered for one cluster; past it only the known ones are kept current. */
    static final int MAX_CLIENTS = 20_000;

    /** Likewise for its routes. */
    static final int MAX_ROUTES = 20_000;

    /** The longest key, in bytes, that surely fits an index entry (PostgreSQL's limit is about 2,700). */
    private static final int LONGEST_KEY = 2_400;

    private static final List<String> CLIENT_KEY =
            List.of("kind", "namedBy", "application", "destination", "subscription");
    private static final List<String> ROUTE_KEY = List.of("kind", "name", "source", "target");

    private static final String CLUSTER_ID = "clusterId";
    private static final String NODE_ID = "nodeId";

    /** One application's use of a destination or a subscription. */
    record Client(Kind kind, ApplicationName application, String destination, String subscription) {}

    /** A use on one cluster. */
    record UseOn(UUID clusterId, Client client) {}

    record KnownClient(Client client, Instant firstSeen, Instant lastSeen) {}

    /** A route as one node has it: another node may have one of the same name in another state. */
    record KnownRoute(
            UUID nodeId,
            RouteKind kind,
            String name,
            String source,
            String target,
            boolean connected,
            Instant firstSeen,
            Instant lastSeen) {}

    record Read(UUID nodeId, Instant at, String errorKind, boolean clientsCut) {}

    private static final String COUNT_CLIENTS = "SELECT count(*) FROM flow_known_client WHERE cluster_id = :clusterId";
    private static final String COUNT_ROUTES = "SELECT count(*) FROM flow_known_route WHERE cluster_id = :clusterId";

    private static final String TOUCH_CLIENT = """
            UPDATE flow_known_client SET last_seen_at = GREATEST(last_seen_at, :at)
             WHERE cluster_id = :clusterId AND kind = :kind AND named_by = :namedBy AND application = :application
               AND destination = :destination AND subscription = :subscription
            """;

    private static final String ADD_CLIENT = """
            INSERT INTO flow_known_client
              (first_seen_at, last_seen_at, kind, application, named_by, destination, subscription, cluster_id)
            VALUES (:at, :at, :kind, :application, :namedBy, :destination, :subscription, :clusterId)
            ON CONFLICT DO NOTHING
            """;

    private static final String TOUCH_ROUTE = """
            UPDATE flow_known_route SET last_seen_at = GREATEST(last_seen_at, :at), connected = :connected
             WHERE node_id = :nodeId AND native_kind = :kind AND name = :name
               AND source = :source AND target = :target
            """;

    private static final String ADD_ROUTE = """
            INSERT INTO flow_known_route
              (first_seen_at, last_seen_at, native_kind, name, source, target, node_id, cluster_id, connected)
            VALUES (:at, :at, :kind, :name, :source, :target, :nodeId, :clusterId, :connected)
            ON CONFLICT DO NOTHING
            """;

    private final NamedParameterJdbcTemplate jdbc;

    /** Records one node's read. A failed read brings no clients and no routes and takes none away. */
    @Transactional
    void record(UUID clusterId, Read read, Collection<Client> clients, Collection<Route> routes) {
        boolean cut = remember(
                clusterId,
                clients.stream().map(c -> params(clusterId, read.at(), c)).toList(),
                CLIENT_KEY,
                COUNT_CLIENTS,
                TOUCH_CLIENT,
                ADD_CLIENT,
                MAX_CLIENTS);
        cut |= remember(
                clusterId,
                routes.stream().map(r -> params(clusterId, read, r)).toList(),
                ROUTE_KEY,
                COUNT_ROUTES,
                TOUCH_ROUTE,
                ADD_ROUTE,
                MAX_ROUTES);
        jdbc.update(
                """
                INSERT INTO flow_known_read (read_at, error_kind, node_id, cluster_id, clients_cut)
                VALUES (:at, :errorKind, :nodeId, :clusterId, :cut)
                ON CONFLICT (node_id) DO UPDATE SET read_at = EXCLUDED.read_at, error_kind = EXCLUDED.error_kind,
                   cluster_id = EXCLUDED.cluster_id, clients_cut = EXCLUDED.clients_cut
                """,
                new MapSqlParameterSource("at", Timestamp.from(read.at()))
                        .addValue("errorKind", read.errorKind())
                        .addValue(NODE_ID, read.nodeId())
                        .addValue(CLUSTER_ID, clusterId)
                        .addValue("cut", read.clientsCut() || cut));
    }

    /**
     * Brings the known rows up to date and adds the new ones the limit leaves room for. Rows go in the order of their
     * key, so two replicas that meet on a cluster while it changes hands wait for each other instead of deadlocking.
     * The two may then pass the limit by one read.
     *
     * @return whether a row was left out
     */
    private boolean remember(
            UUID clusterId,
            List<MapSqlParameterSource> rows,
            List<String> key,
            String count,
            String touch,
            String add,
            int max) {
        SortedMap<String, MapSqlParameterSource> byKey = new TreeMap<>();
        boolean cut = false;
        for (MapSqlParameterSource row : rows) {
            String id = key.stream().map(k -> String.valueOf(row.getValue(k))).collect(Collectors.joining("\0"));
            if (id.getBytes(StandardCharsets.UTF_8).length > LONGEST_KEY) {
                cut = true;
            } else {
                byKey.put(id, row);
            }
        }
        if (byKey.isEmpty()) {
            return cut;
        }
        List<MapSqlParameterSource> ordered = List.copyOf(byKey.values());
        int[] touched = jdbc.batchUpdate(touch, ordered.toArray(SqlParameterSource[]::new));
        List<MapSqlParameterSource> added = new ArrayList<>();
        for (int i = 0; i < touched.length; i++) {
            if (touched[i] == 0) {
                added.add(ordered.get(i));
            }
        }
        if (added.isEmpty()) {
            return cut;
        }
        Long held = jdbc.queryForObject(count, Map.of(CLUSTER_ID, clusterId), Long.class);
        int room = (int) Math.max(0, Math.min(added.size(), max - (held == null ? 0 : held)));
        if (room > 0) {
            jdbc.batchUpdate(add, added.subList(0, room).toArray(SqlParameterSource[]::new));
        }
        return cut || room < added.size();
    }

    List<KnownClient> clients(UUID clusterId) {
        return jdbc.query(
                """
                SELECT * FROM flow_known_client WHERE cluster_id = :clusterId
                 ORDER BY kind, named_by, application, destination, subscription
                """,
                Map.of(CLUSTER_ID, clusterId),
                (rs, i) -> new KnownClient(
                        client(rs),
                        rs.getTimestamp("first_seen_at").toInstant(),
                        rs.getTimestamp("last_seen_at").toInstant()));
    }

    private static Client client(ResultSet rs) throws SQLException {
        return new Client(
                Kind.valueOf(rs.getString("kind")),
                new ApplicationName(rs.getString("application"), By.valueOf(rs.getString("named_by"))),
                rs.getString("destination"),
                rs.getString("subscription"));
    }

    /** What the applications whose name contains {@code text} use, one application after another. */
    List<UseOn> usesBy(String text, Collection<UUID> clusterIds, int limit, int offset) {
        if (clusterIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query(
                """
                SELECT * FROM flow_known_client
                 WHERE cluster_id IN (:clusterIds) AND position(lower(:text) IN lower(application)) > 0
                 ORDER BY position(lower(:text) IN lower(application)) > 1, application, named_by, cluster_id, kind,
                          destination, subscription
                 LIMIT :limit OFFSET :offset
                """,
                Map.of("clusterIds", clusterIds, "text", text, "limit", limit, "offset", offset),
                (rs, i) -> new UseOn(rs.getObject("cluster_id", UUID.class), client(rs)));
    }

    List<KnownRoute> routes(UUID clusterId) {
        return jdbc.query("""
                SELECT * FROM flow_known_route WHERE cluster_id = :clusterId
                 ORDER BY node_id, native_kind, name, source, target
                """, Map.of(CLUSTER_ID, clusterId), (rs, i) -> route(rs));
    }

    private static KnownRoute route(ResultSet rs) throws SQLException {
        return new KnownRoute(
                rs.getObject("node_id", UUID.class),
                RouteKind.valueOf(rs.getString("native_kind")),
                rs.getString("name"),
                rs.getString("source"),
                rs.getString("target"),
                rs.getBoolean("connected"),
                rs.getTimestamp("first_seen_at").toInstant(),
                rs.getTimestamp("last_seen_at").toInstant());
    }

    /** The links to other clusters that these clusters have, {@link #MAX_LINKS_BETWEEN} at most. */
    Map<UUID, List<KnownRoute>> linksBetweenClusters(Collection<UUID> clusterIds) {
        Map<UUID, List<KnownRoute>> found = new LinkedHashMap<>();
        if (!clusterIds.isEmpty()) {
            jdbc.query("""
                    SELECT * FROM flow_known_route
                     WHERE cluster_id IN (:clusterIds) AND native_kind IN ('SHOVEL', 'FEDERATION')
                     ORDER BY node_id, native_kind, name, source, target
                     LIMIT :limit
                    """, Map.of("clusterIds", clusterIds, "limit", MAX_LINKS_BETWEEN), rs -> {
                found.computeIfAbsent(rs.getObject("cluster_id", UUID.class), k -> new ArrayList<>())
                        .add(route(rs));
            });
        }
        return found;
    }

    /** The clusters among {@code clusterIds} where a client that gave one of these names itself was seen. */
    Set<UUID> clustersOf(Collection<String> clientIds, Collection<UUID> clusterIds) {
        if (clientIds.isEmpty() || clusterIds.isEmpty()) {
            return Set.of();
        }
        // Arrays, because a list becomes one parameter per name and a statement takes 65,535 of them.
        return new HashSet<>(jdbc.getJdbcOperations()
                .queryForList("""
                        SELECT DISTINCT cluster_id FROM flow_known_client
                         WHERE application = ANY (?::text[]) AND cluster_id = ANY (?) AND named_by = 'CLIENT_ID'
                        """, UUID.class, clientIds.toArray(String[]::new), clusterIds.toArray(UUID[]::new)));
    }

    List<Read> reads(UUID clusterId) {
        return jdbc.query(
                "SELECT * FROM flow_known_read WHERE cluster_id = :clusterId",
                Map.of(CLUSTER_ID, clusterId),
                (rs, i) -> new Read(
                        rs.getObject("node_id", UUID.class),
                        rs.getTimestamp("read_at").toInstant(),
                        rs.getString("error_kind"),
                        rs.getBoolean("clients_cut")));
    }

    private static MapSqlParameterSource params(UUID clusterId, Instant at, Client c) {
        return new MapSqlParameterSource("at", Timestamp.from(at))
                .addValue(CLUSTER_ID, clusterId)
                .addValue("kind", c.kind().name())
                .addValue("application", c.application().name())
                .addValue("namedBy", c.application().by().name())
                .addValue("destination", c.destination())
                .addValue("subscription", c.subscription());
    }

    private static MapSqlParameterSource params(UUID clusterId, Read read, Route r) {
        return new MapSqlParameterSource("at", Timestamp.from(read.at()))
                .addValue(NODE_ID, read.nodeId())
                .addValue(CLUSTER_ID, clusterId)
                .addValue("kind", r.kind().name())
                .addValue("name", r.name() == null ? "" : r.name())
                .addValue("source", r.source() == null ? "" : r.source())
                .addValue("target", r.target() == null ? "" : r.target())
                .addValue("connected", r.connected());
    }
}
