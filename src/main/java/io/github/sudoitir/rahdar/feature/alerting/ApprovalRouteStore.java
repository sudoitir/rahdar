package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalRoute.Facts;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertDeliveryEntity;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.plugin.PluginInstallStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * The SQL of {@code approval_notice_route}, and of the notices that follow from it. Callers own the transactions. A
 * statement has little time, because one runs inside every decision about a request.
 */
@Component
class ApprovalRouteStore {

    /** The source of these notices in the delivery log. A plugin id has a hyphen, so none can be called this. */
    static final String SOURCE = "approvals";

    private static final int TIMEOUT_SECONDS = 2;

    private static final int BATCH = 100;

    private static final String SELECT = """
            SELECT r.channel_id, r.events, r.content, r.environment_ids, r.cluster_ids, r.stands_aside_for, r.handed_over,
                   r.settled, r.updated_at, r.updated_by, c.name, c.kind, c.enabled
              FROM approval_notice_route r JOIN notification_channel c ON c.id = r.channel_id""";

    private final JdbcTemplate jdbc;

    ApprovalRouteStore(JdbcTemplate shared) {
        this.jdbc = new JdbcTemplate(Objects.requireNonNull(shared.getDataSource()));
        this.jdbc.setQueryTimeout(TIMEOUT_SECONDS);
    }

    /** A route with what a reader needs to know of its channel. */
    record Routed(ApprovalRoute route, String channel, String kind, boolean enabled) {}

    /** Every route, by the name of its channel. */
    List<Routed> all() {
        return jdbc.query(SELECT + " ORDER BY c.name, c.id", (rs, _) -> routed(rs));
    }

    Optional<Routed> find(UUID channelId) {
        return jdbc.query(SELECT + " WHERE r.channel_id = ?", (rs, _) -> routed(rs), channelId).stream()
                .findFirst();
    }

    /** The plugin that decides now, or {@code null}. */
    String decidingPlugin() {
        return ApprovalProviderRegistry.armedPluginId(jdbc).orElse(null);
    }

    /** Whether the plugin runs or is starting. One that failed or cannot run tells nobody anything until it does. */
    boolean runs(String pluginId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM plugin_install WHERE id = ? AND status IN (?, ?))",
                Boolean.class,
                pluginId,
                PluginInstallStatus.ACTIVE.dbValue(),
                PluginInstallStatus.ACTIVATING.dbValue()));
    }

    /** A cluster as a notice names it and a limit reaches it. */
    record Place(String name, UUID environmentId) {}

    /** The clusters that are still here, by id. By SQL and not through their module: see {@link ApprovalRequestNotifier}. */
    Map<UUID, Place> places(Collection<UUID> clusterIds) {
        Map<UUID, Place> places = new HashMap<>();
        jdbc.query(
                connection -> {
                    var select = connection.prepareStatement(
                            "SELECT id, name, environment_id FROM any_cluster WHERE id = ANY (?)");
                    select.setArray(1, connection.createArrayOf("uuid", clusterIds.toArray()));
                    return select;
                },
                (ResultSet rs) -> {
                    places.put(
                            rs.getObject("id", UUID.class),
                            new Place(rs.getString("name"), rs.getObject("environment_id", UUID.class)));
                });
        return places;
    }

    void put(UUID channelId, Facts facts, String by) {
        jdbc.update(connection -> {
            var put = connection.prepareStatement("""
                    INSERT INTO approval_notice_route (channel_id, events, content, environment_ids, cluster_ids,
                        stands_aside_for, handed_over, settled, updated_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (channel_id) DO UPDATE SET events = excluded.events, content = excluded.content,
                        environment_ids = excluded.environment_ids, cluster_ids = excluded.cluster_ids,
                        stands_aside_for = excluded.stands_aside_for, handed_over = excluded.handed_over,
                        settled = excluded.settled, updated_by = excluded.updated_by, updated_at = now()""");
            put.setObject(1, channelId);
            put.setArray(
                    2,
                    connection.createArrayOf(
                            "text", facts.events().stream().map(Enum::name).toArray()));
            put.setString(3, facts.content().name());
            put.setArray(
                    4, connection.createArrayOf("uuid", facts.environmentIds().toArray()));
            put.setArray(5, connection.createArrayOf("uuid", facts.clusterIds().toArray()));
            put.setString(6, facts.standsAsideFor());
            put.setBoolean(7, facts.handedOver());
            put.setBoolean(8, facts.settled());
            put.setString(9, by);
            return put;
        });
    }

    /** Holds every channel's route still until the transaction ends. Alerts can still be queued. */
    void lockChannels() {
        jdbc.query("SELECT id FROM notification_channel ORDER BY id FOR NO KEY UPDATE", _ -> {});
    }

    void delete(UUID channelId) {
        jdbc.update("DELETE FROM approval_notice_route WHERE channel_id = ?", channelId);
    }

    /** Forgets what the plugin handed over and that never started. */
    void forgetWaiting(String pluginId) {
        jdbc.update(
                "DELETE FROM approval_notice_route WHERE handed_over AND NOT settled AND stands_aside_for = ?",
                pluginId);
    }

    /** What the plugin handed over has started. It still stands aside should the plugin come back. */
    void settle(String pluginId) {
        jdbc.update(
                "UPDATE approval_notice_route SET settled = true WHERE handed_over AND stands_aside_for = ?", pluginId);
    }

    /** The channels to which this source sent something lately, as far back as the delivery log is kept. */
    Set<UUID> toldBy(String source) {
        return Set.copyOf(jdbc.queryForList(
                "SELECT DISTINCT channel_id FROM alert_delivery WHERE source = ? AND created_at > now() - interval '30 days'",
                UUID.class,
                source));
    }

    /** What one channel is told about one event of a request. */
    record Queued(UUID channelId, UUID requestId, ApprovalNoticeEvent event, String payload) {}

    /**
     * Queues them in this order, in the caller's transaction. A request passes each event once, and the key says so once
     * more. There is no hourly limit: it would have to refuse a decision.
     */
    void queue(List<Queued> notices) {
        jdbc.batchUpdate(
                "INSERT INTO alert_delivery (kind, source, channel_id, subject_id, payload, dedupe_key)"
                        + " VALUES (?, ?, ?, ?, ?::jsonb, ?) ON CONFLICT DO NOTHING",
                notices,
                BATCH,
                (insert, notice) -> {
                    insert.setString(1, AlertDeliveryEntity.NOTICE);
                    insert.setString(2, SOURCE);
                    insert.setObject(3, notice.channelId());
                    insert.setObject(4, notice.requestId());
                    insert.setString(5, notice.payload());
                    insert.setString(6, notice.requestId() + ":" + notice.event() + ":" + notice.channelId());
                });
    }

    private static Routed routed(ResultSet rs) throws SQLException {
        Facts facts = new Facts(
                Arrays.stream((String[]) rs.getArray("events").getArray())
                        .map(ApprovalNoticeEvent::valueOf)
                        .toList(),
                ApprovalNoticeContent.valueOf(rs.getString("content")),
                List.of((UUID[]) rs.getArray("environment_ids").getArray()),
                List.of((UUID[]) rs.getArray("cluster_ids").getArray()),
                rs.getString("stands_aside_for"),
                rs.getBoolean("handed_over"),
                rs.getBoolean("settled"));
        return new Routed(
                new ApprovalRoute(
                        rs.getObject("channel_id", UUID.class),
                        facts,
                        rs.getTimestamp("updated_at").toInstant(),
                        rs.getString("updated_by")),
                rs.getString("name"),
                rs.getString("kind"),
                rs.getBoolean("enabled"));
    }
}
