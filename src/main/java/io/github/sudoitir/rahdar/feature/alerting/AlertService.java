package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertFiringRepository;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.AlertRuleRepository;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertStartsView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertWeekView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ClusterFiringCountView;
import io.github.sudoitir.rahdar.kernel.core.Cursor;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.core.HistoryPage;
import io.github.sudoitir.rahdar.kernel.core.ReadRouting;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.core.Routed;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.clusters.RahdarInfo;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PostFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read side of alert firings — current and historical (alerting spec). A cluster's view also holds
 * the installation's firings (ADR-0135), for a caller with the global grant.
 */
@Service
@RequiredArgsConstructor
public class AlertService {

    private final AlertFiringRepository firingRepo;
    private final AlertRuleRepository ruleRepo;
    private final AlertViewMapper mapper;
    private final ClusterAccessGuard clusterAccess;
    private final PermissionResolver perm;
    private final AlertRuleService ruleService;
    private final ActorResolver actors;
    private final HeavyRequests heavy;
    private final ReadRouting routing;
    private final RahdarInfo info;
    private final Clock clock;

    /** A page of the history: a few at once per user, the page size at most, and the database's 30 s. */
    static final HeavyRequests.Endpoint HISTORY =
            new HeavyRequests.Endpoint("alert history reads", 4, Duration.ofSeconds(30), ResourceQuery.MAX_SIZE);

    @Transactional(readOnly = true)
    public List<AlertFiringView> firingNow(UUID clusterId) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_READ);
        return views(openOf(clusterId, perm.can(AlertPermissions.ALERT_READ)));
    }

    /**
     * Every open firing, newest first, of each cluster the caller may read alerts on, filtered as that
     * cluster's own list is, and the installation's for a caller with the global grant. {@code clusterId}
     * narrows it to one cluster (and leaves the installation's out); a cluster the caller may not read alerts on,
     * registered or not, is refused as not found, never answered as empty. A caller who may read alerts nowhere is refused.
     */
    @Transactional(readOnly = true)
    public List<AlertFiringView> firingAcrossClusters(UUID clusterId) {
        boolean installation = perm.can(AlertPermissions.ALERT_READ);
        List<UUID> readable =
                List.copyOf(info.clustersHolding(AlertPermissions.ALERT_READ).keySet());
        requireSome(readable, installation);
        List<AlertFiringEntity> open = new ArrayList<>();
        if (clusterId == null) {
            readable.forEach(id -> open.addAll(openOf(id, false)));
            if (installation) {
                open.addAll(firingRepo.findByClusterIdIsNullAndResolvedAtIsNullOrderByStartedAtDesc());
            }
        } else if (readable.contains(clusterId)) {
            open.addAll(openOf(clusterId, false));
        } else {
            // Refused as the cluster's own alerts screen refuses it, and the same for an id nobody registered: an
            // empty list would say nothing fires there, and two different answers would say which clusters exist.
            clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_READ);
        }
        open.sort(Comparator.comparing(AlertFiringEntity::getStartedAt).reversed());
        return views(open);
    }

    /**
     * What fired in the last seven days beside the seven before, over the alerts the caller may see: the same ones as
     * {@link #firingAcrossClusters} and each cluster's history show them. Refused for a caller who may read alerts nowhere.
     */
    public AlertWeekView week() {
        AlertWeek.Reach reach = reach(Set.of());
        requireSome(info.clustersHolding(AlertPermissions.ALERT_READ).keySet(), reach.installation());
        return heavy.run(
                        HISTORY,
                        actors.resolve().displayName(),
                        run -> run.read(routing, client -> AlertWeek.read(client, reach, clock.instant())))
                .value();
    }

    /**
     * The alerts that started between the two instants, newest first, over the ones the caller may see. {@code clusters}
     * narrows them, and leaves the installation's out; one the caller may not read alerts on is left out like one that
     * is not there, and a caller who may read none gets none: marks on a chart are no reason to refuse and record it.
     * {@code subscription} narrows them to the alerts about that name.
     */
    public AlertStartsView started(Set<UUID> clusters, FiringTime time, String subscription) {
        AlertWeek.Reach reach = reach(clusters);
        if (reach.clusters().isEmpty() && reach.rules().isEmpty() && !reach.installation()) {
            return new AlertStartsView(false, List.of());
        }
        return heavy.run(
                        HISTORY,
                        actors.resolve().displayName(),
                        run -> run.read(routing, client -> AlertStarts.read(client, reach, time, subscription)))
                .value();
    }

    /** Whose alerts the caller may read, of {@code asked}, or of every cluster and the installation when it is empty. */
    private AlertWeek.Reach reach(Set<UUID> asked) {
        boolean installation = perm.can(AlertPermissions.ALERT_READ);
        Set<UUID> readable = info.clustersHolding(AlertPermissions.ALERT_READ).keySet();
        List<UUID> whole = new ArrayList<>();
        List<UUID> rules = new ArrayList<>();
        for (UUID id : readable) {
            if (!asked.isEmpty() && !asked.contains(id)) {
                continue;
            }
            if (clusterAccess.holds(id, Permissions.SUBSCRIPTION_READ)) {
                whole.add(id);
            } else {
                rules.addAll(visibleRuleIds(id, false));
            }
        }
        return new AlertWeek.Reach(whole, rules, installation && asked.isEmpty());
    }

    private static void requireSome(Collection<UUID> readable, boolean installation) {
        if (readable.isEmpty() && !installation) {
            throw new ResourceForbiddenException(
                    AlertPermissions.ALERT_READ,
                    "cluster",
                    "any",
                    "Reading alerts needs the " + AlertPermissions.ALERT_READ
                            + " permission on a cluster or installation-wide.");
        }
    }

    /** A cluster's open firings the caller may see, and the installation's too when {@code installation}. */
    private List<AlertFiringEntity> openOf(UUID clusterId, boolean installation) {
        boolean everything = clusterAccess.holds(clusterId, Permissions.SUBSCRIPTION_READ);
        return firingRepo.findOpenVisible(clusterId, installation, everything, visibleRuleIds(clusterId, everything));
    }

    private List<AlertFiringView> views(List<AlertFiringEntity> open) {
        Map<UUID, String> names = ruleNames(open);
        return open.stream()
                .map(f -> mapper.firing(f, names.get(f.getRuleId())))
                .toList();
    }

    /**
     * The cluster's firings, newest first, resolved and open. By page number for the first
     * {@value HistoryPage#MAX_OFFSET} rows, with a total; by {@code after} beyond that, which costs the same however
     * deep it reads and has no total. Read from the replica when there is one and it is current.
     */
    public HistoryPage<AlertFiringView> history(UUID clusterId, ResourceQuery paging, Cursor after) {
        return history(clusterId, paging, after, FiringTime.ANY);
    }

    /** The same, of the firings that were open at some moment of {@code time}. */
    public HistoryPage<AlertFiringView> history(UUID clusterId, ResourceQuery paging, Cursor after, FiringTime time) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_READ);
        if (after == null) {
            HistoryPage.requireReachable(paging);
        }
        boolean everything = clusterAccess.holds(clusterId, Permissions.SUBSCRIPTION_READ);
        boolean installation = perm.can(AlertPermissions.ALERT_READ);
        List<UUID> ruleIds = visibleRuleIds(clusterId, everything);
        Routed<Slice> routed = heavy.run(
                HISTORY,
                actors.resolve().displayName(),
                run -> run.read(
                        routing,
                        client -> slice(client, clusterId, installation, everything, ruleIds, paging, after, time)));
        Slice slice = routed.value();
        boolean more = slice.rows().size() > paging.size();
        List<AlertFiringView> shown = more ? slice.rows().subList(0, paging.size()) : slice.rows();
        return new HistoryPage<>(
                shown,
                paging.page(),
                paging.size(),
                slice.count(),
                more,
                more ? new Cursor(shown.getLast().seq(), 0).encode() : null,
                routed.fromReplica());
    }

    private record Slice(List<AlertFiringView> rows, Long count) {}

    /** One more row than the page holds, so there is a next page when it comes back; and the total, by page number. */
    private static Slice slice(
            JdbcClient client,
            UUID clusterId,
            boolean installation,
            boolean everything,
            List<UUID> ruleIds,
            ResourceQuery paging,
            Cursor after,
            FiringTime time) {
        StringBuilder visible = new StringBuilder("((f.cluster_id = :cluster");
        visible.append(everything ? "" : " AND f.rule_id IN (:ruleIds)").append(")");
        visible.append(installation ? " OR f.cluster_id IS NULL" : "").append(")");
        Map<String, Object> bounds = new HashMap<>();
        if (time.from() != null) {
            visible.append(" AND (f.resolved_at IS NULL OR f.resolved_at >= :from)");
            bounds.put("from", time.from().atOffset(ZoneOffset.UTC));
        }
        if (time.to() != null) {
            visible.append(" AND f.started_at <= :to");
            bounds.put("to", time.to().atOffset(ZoneOffset.UTC));
        }
        JdbcClient.StatementSpec spec = client.sql(
                        "SELECT f.seq, f.rule_id, f.cluster_id, coalesce(r.name, f.rule_name) AS rule_name,"
                                + " f.subject_key, f.severity, f.value, f.started_at, f.resolved_at, f.acknowledged_at,"
                                + " f.acknowledged_by, f.closed_because, f.held_since FROM alert_firing f"
                                + " LEFT JOIN alert_rule r ON r.id = f.rule_id WHERE " + visible
                                + (after == null ? "" : " AND f.seq < :afterSeq")
                                + " ORDER BY f.seq DESC LIMIT :limit OFFSET :offset")
                .params(bounds)
                .param("cluster", clusterId)
                .param("limit", paging.size() + 1)
                .param("offset", after == null ? paging.offset() : 0);
        if (!everything) {
            spec = spec.param("ruleIds", ruleIds);
        }
        if (after != null) {
            spec = spec.param("afterSeq", after.major());
        }
        List<AlertFiringView> rows = spec.query(AlertService::row).list();
        if (after != null) {
            return new Slice(rows, null);
        }
        JdbcClient.StatementSpec count = client.sql("SELECT count(*) FROM alert_firing f WHERE " + visible)
                .params(bounds)
                .param("cluster", clusterId);
        if (!everything) {
            count = count.param("ruleIds", ruleIds);
        }
        return new Slice(rows, count.query(Long.class).single());
    }

    private static AlertFiringView row(ResultSet rs, int i) throws SQLException {
        OffsetDateTime resolved = rs.getObject("resolved_at", OffsetDateTime.class);
        OffsetDateTime held = rs.getObject("held_since", OffsetDateTime.class);
        OffsetDateTime acknowledged = rs.getObject("acknowledged_at", OffsetDateTime.class);
        return new AlertFiringView(
                rs.getLong("seq"),
                rs.getObject("rule_id", UUID.class),
                rs.getObject("cluster_id", UUID.class),
                AlertViewMapper.nameKept(rs.getString("rule_name")),
                rs.getString("subject_key"),
                rs.getString("severity"),
                rs.getObject("value", Double.class),
                rs.getObject("started_at", OffsetDateTime.class).toInstant(),
                resolved == null ? null : resolved.toInstant(),
                acknowledged == null ? null : acknowledged.toInstant(),
                rs.getString("acknowledged_by"),
                rs.getString("closed_because"),
                held == null ? null : held.toInstant());
    }

    /**
     * Cross-cluster open-firing counts for the shell badge, filtered to what the caller may see.
     * The installation's count has a null cluster, which the filter passes only for the global grant.
     */
    @PostFilter(
            "@perm.can(filterObject.clusterId(), T(io.github.sudoitir.rahdar.feature.alerting.AlertPermissions).ALERT_READ)")
    @Transactional(readOnly = true)
    public List<ClusterFiringCountView> firingCounts() {
        return firingRepo.firingCountsByCluster().stream()
                .map(c -> {
                    long visible = visibleCount(c.getClusterId(), c.getFiring());
                    // The earliest start may belong to a firing the caller may not see.
                    return new ClusterFiringCountView(
                            c.getClusterId(), visible, visible == c.getFiring() ? c.getSince() : null);
                })
                .toList();
    }

    /** A cluster's count of firings, less those of rules the caller may not see; the installation's is unchanged. */
    private long visibleCount(UUID clusterId, long firing) {
        if (clusterId == null
                || !perm.can(clusterId, AlertPermissions.ALERT_READ)
                || clusterAccess.holds(clusterId, Permissions.SUBSCRIPTION_READ)) {
            return firing;
        }
        return firingRepo.countByClusterIdAndResolvedAtIsNullAndRuleIdIn(clusterId, visibleRuleIds(clusterId, false));
    }

    /**
     * The cluster's rules the caller may see, whose firings they may see: all of them for a caller who reads
     * every queue. Never empty, as an empty collection cannot be bound.
     */
    private List<UUID> visibleRuleIds(UUID clusterId, boolean everything) {
        if (everything) {
            return List.of(new UUID(0, 0));
        }
        List<UUID> ids = ruleRepo.findByClusterId(clusterId).stream()
                .filter(r -> ruleService.seen(clusterId, r))
                .map(AlertRuleEntity::getId)
                .toList();
        return ids.isEmpty() ? List.of(new UUID(0, 0)) : ids;
    }

    private Map<UUID, String> ruleNames(List<AlertFiringEntity> firings) {
        List<UUID> ruleIds =
                firings.stream().map(AlertFiringEntity::getRuleId).distinct().toList();
        if (ruleIds.isEmpty()) {
            return Map.of();
        }
        return ruleRepo.findAllById(ruleIds).stream()
                .collect(Collectors.toMap(AlertRuleEntity::getId, AlertRuleEntity::getName));
    }
}
