package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.MaintenanceRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.MaintenanceView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Planned work on a cluster. While a window covers what an alert is about, the alert is judged and recorded and not sent;
 * one that still fires when no window covers it any more is sent then ({@link AlertEvaluator#sendHeld}). Starting one
 * silences alerts, so it passes the approval gate; ending one only lets them through again, so it does not.
 */
@Service
@RequiredArgsConstructor
public class MaintenanceWindows {

    /** Longer than this is not maintenance: a rule that must stay silent is switched off. */
    static final Duration LONGEST = Duration.ofDays(30);

    /** How long a window that has ended is still listed. */
    private static final Duration LISTED = Duration.ofDays(7);

    private static final String AUDIT_TARGET = "MAINTENANCE_WINDOW";

    private static final String OF_CLUSTER = """
            SELECT id, cluster_id, starts_at, ends_at, subscription_pattern, reason, created_by, created_at
              FROM alert_maintenance WHERE cluster_id = ? AND ends_at > ? ORDER BY starts_at DESC, id DESC
            """;

    private final JdbcTemplate jdbc;
    private final ClusterAccessGuard clusterAccess;
    private final ActorResolver actors;
    private final AuditService audit;
    private final AuditedChange changes;
    private final OperationGate gate;
    private final SseHub hub;

    /**
     * What the gate holds of a window.
     *
     * @param startsAt null for one that starts when it is allowed
     * @param minutes how long it lasts, and not when it ends: the wait for an approval must not use it up
     * @param pattern the subscriptions it covers, or null for all the cluster's alerts
     */
    record MaintenanceStartParams(UUID clusterId, Instant startsAt, long minutes, String pattern, String reason) {

        /** When it ends if it starts now, or at its own time. */
        Instant endsAt(Instant now) {
            return (startsAt == null ? now : startsAt).plus(Duration.ofMinutes(minutes));
        }
    }

    public List<MaintenanceView> list(UUID clusterId) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_READ);
        return seen(clusterId, Instant.now().minus(LISTED));
    }

    public MaintenanceView start(UUID clusterId, MaintenanceRequest request) {
        return gatedStart(planStart(clusterId, request));
    }

    /** Ends a window now, or drops one that has not begun. */
    public void end(UUID clusterId, UUID windowId) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_WRITE);
        MaintenanceView window = seen(clusterId, Instant.now()).stream()
                .filter(w -> w.id().equals(windowId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Maintenance window", windowId));
        AuditEvent event = begin("END_MAINTENANCE", clusterId, window.reason(), Map.of("window", windowId));
        changes.run(event, () -> {
            jdbc.update("DELETE FROM alert_maintenance WHERE id = ? AND starts_at >= now()", windowId);
            jdbc.update("UPDATE alert_maintenance SET ends_at = now() WHERE id = ? AND ends_at > now()", windowId);
            hub.publish(clusterId, "alerts");
            return windowId;
        });
    }

    // ---- for the gate --------------------------------------------------------------------------

    MaintenanceStartParams planStart(UUID clusterId, MaintenanceRequest request) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_WRITE);
        String pattern = request.subscriptionPattern() == null
                        || request.subscriptionPattern().isBlank()
                ? null
                : request.subscriptionPattern().strip();
        if (pattern != null && pattern.contains("#")) {
            throw new IllegalArgumentException("subscriptionPattern: use * for any run of characters; # is not one.");
        }
        // It hides alerts from everybody, so it needs every subscription it covers, as a rule that watches them does.
        clusterAccess.requireOnAll(clusterId, ResourceType.SUBSCRIPTION, names(pattern), Permissions.SUBSCRIPTION_READ);
        MaintenanceStartParams p = new MaintenanceStartParams(
                clusterId,
                request.startsAt(),
                request.minutes(),
                pattern,
                request.reason().strip());
        requireSensible(p);
        return p;
    }

    /** Checked again when it runs: a request can wait for approval until its window is over. */
    private static void requireSensible(MaintenanceStartParams p) {
        if (p.minutes() < 1 || p.minutes() > LONGEST.toMinutes()) {
            throw new IllegalArgumentException("minutes: a window lasts from a minute to " + LONGEST.toDays()
                    + " days. To silence a rule for longer, switch it off.");
        }
        Instant now = Instant.now();
        if (!p.endsAt(now).isAfter(now)) {
            throw new IllegalArgumentException("startsAt: this window would already be over.");
        }
    }

    void replay(MaintenanceStartParams p) {
        gatedStart(
                planStart(p.clusterId(), new MaintenanceRequest(p.startsAt(), p.minutes(), p.pattern(), p.reason())));
    }

    @Gated("maintenance.start")
    private MaintenanceView gatedStart(MaintenanceStartParams p) {
        return gate.run(Operation.of(p), () -> {
            Map<String, Object> facts = new HashMap<>();
            facts.put("minutes", p.minutes());
            if (p.startsAt() != null) {
                facts.put("startsAt", p.startsAt().toString());
            }
            if (p.pattern() != null) {
                facts.put("subscriptions", p.pattern());
            }
            AuditEvent event = begin("START_MAINTENANCE", p.clusterId(), p.reason(), facts);
            return changes.run(event, () -> {
                requireSensible(p);
                MaintenanceView window = jdbc.queryForObject(
                        """
                        INSERT INTO alert_maintenance (starts_at, ends_at, subscription_pattern, reason, created_by, cluster_id)
                        VALUES (greatest(coalesce(?::timestamptz, now()), now()), ?, ?, ?, ?, ?)
                        RETURNING id, cluster_id, starts_at, ends_at, subscription_pattern, reason, created_by, created_at
                        """,
                        MaintenanceWindows::view,
                        p.startsAt() == null ? null : Timestamp.from(p.startsAt()),
                        Timestamp.from(p.endsAt(Instant.now())),
                        p.pattern(),
                        p.reason(),
                        actors.resolve().displayName(),
                        p.clusterId());
                hub.publish(p.clusterId(), "alerts");
                return window;
            });
        });
    }

    private AuditEvent begin(String action, UUID clusterId, String reason, Map<String, ?> params) {
        return audit.begin(actors.resolve(), action, AUDIT_TARGET, reason, clusterId, null, params, false);
    }

    // ---- for the evaluator ---------------------------------------------------------------------

    /** What is under maintenance on a cluster at this moment; for an installation's rule, nothing ever is. */
    Covered now(UUID clusterId) {
        if (clusterId == null) {
            return new Covered(List.of());
        }
        return new Covered(jdbc.query(
                """
                SELECT subscription_pattern FROM alert_maintenance
                 WHERE cluster_id = ? AND starts_at <= now() AND ends_at > now()
                """, (rs, _) -> new AlertScope(null, rs.getString("subscription_pattern"), null, null), clusterId));
    }

    /** The patterns of the windows that are open; one without a pattern covers everything on the cluster. */
    record Covered(List<AlertScope> open) {

        boolean covers(String subjectKey) {
            String subscription = AlertSubject.of(subjectKey).subscription();
            return open.stream()
                    .anyMatch(w -> w.subscriptionPattern() == null
                            || (subscription != null && w.matchesSubscription(subscription)));
        }
    }

    /** Those over subscriptions the caller may read, as with the rules: a pattern and a reason tell what is there. */
    private List<MaintenanceView> seen(UUID clusterId, Instant endsAfter) {
        return ofCluster(clusterId, endsAfter).stream()
                .filter(w -> clusterAccess.mayOnAll(
                        clusterId,
                        ResourceType.SUBSCRIPTION,
                        names(w.subscriptionPattern()),
                        Permissions.SUBSCRIPTION_READ))
                .toList();
    }

    private static String names(String pattern) {
        return new AlertScope(null, pattern, null, null).subscriptionNames();
    }

    private List<MaintenanceView> ofCluster(UUID clusterId, Instant endsAfter) {
        return jdbc.query(OF_CLUSTER, MaintenanceWindows::view, clusterId, Timestamp.from(endsAfter));
    }

    private static MaintenanceView view(ResultSet rs, int row) throws SQLException {
        return new MaintenanceView(
                rs.getObject("id", UUID.class),
                rs.getObject("cluster_id", UUID.class),
                rs.getTimestamp("starts_at").toInstant(),
                rs.getTimestamp("ends_at").toInstant(),
                rs.getString("subscription_pattern"),
                rs.getString("reason"),
                rs.getString("created_by"),
                rs.getTimestamp("created_at").toInstant());
    }
}
