package io.github.sudoitir.rahdar.feature.setupreview;

import io.github.sudoitir.rahdar.feature.alerting.AlertPermissions;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.FindingKey;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingAcceptanceEntity;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingAcceptanceRepository;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingEntity;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingRepository;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupReviewEntity;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupReviewRepository;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.AcceptRiskRequest;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.AcceptanceView;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.EvidenceView;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.NotAssessedView;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.ReviewedNodeView;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.SetupFindingView;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.SetupReviewView;
import io.github.sudoitir.rahdar.feature.setupreview.web.SetupReviewViews.SeverityCountsView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterLock;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNodes;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs and reads setup reviews, and records risk acceptances (ADR-0106).
 *
 * <p>A review reads every manageable node — one batched POST each, outside any transaction — then
 * evaluates {@link SetupRules} and hands the result to {@link SetupReviewStore}. It runs under the
 * cluster's {@code SETUP_REVIEW} lock, so two Rahdar instances never review one cluster at once,
 * and never writes to a broker.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SetupReviewService {

    public static final String TOPIC = "setup-review";
    private static final String REASON = "reason";

    private final ClusterDirectory clusters;
    private final BrokerConnections connections;
    private final SetupReader reader;
    private final SetupReviewStore store;
    private final SetupReviewRepository reviews;
    private final SetupFindingRepository findings;
    private final SetupFindingAcceptanceRepository acceptances;
    private final ClusterLock lock;
    private final SettingsService settings;
    private final SseHub hub;
    private final ClusterAccessGuard clusterAccess;
    private final AuditService audit;
    private final ActorResolver actorResolver;
    private final ObjectMapper mapper;
    private final ArtemisNodes artemisNodes;
    private final ClusterKinds kinds;
    private final OperationGate gate;
    private final AuditedChange changes;

    /** The latest review of a cluster, never running one. */
    @Transactional(readOnly = true)
    public SetupReviewView view(UUID clusterId) {
        clusterAccess.requireCluster(clusterId, Permissions.CLUSTER_READ);
        return render(clusterId, null);
    }

    /**
     * Reviews a cluster now. Sooner than the minimum spacing after the last review, or while another
     * review of it is running, the current review is returned with the reason instead.
     */
    public SetupReviewView run(UUID clusterId) {
        clusterAccess.requireCluster(clusterId, Permissions.CLUSTER_READ);
        clusters.cluster(clusterId).orElseThrow(() -> new NotFoundException("cluster", clusterId));
        Duration spacing = settings.duration(SetupReviewSettings.MIN_INTERVAL);
        SetupReviewEntity last = reviews.findById(clusterId).orElse(null);
        if (last != null) {
            Duration since = Duration.between(last.getReviewedAt(), Instant.now());
            if (since.compareTo(spacing) < 0) {
                long wait = Math.max(1, spacing.minus(since).toSeconds());
                return render(
                        clusterId,
                        "Reviewed " + Math.max(0, since.toSeconds()) + "s ago; the next review can run in " + wait
                                + "s. Showing the last review.");
            }
        }
        AtomicBoolean ran = new AtomicBoolean();
        boolean held = lock.runIfHeld(clusterId, ClusterLock.Scope.SETUP_REVIEW, () -> {
            review(clusterId);
            ran.set(true);
        });
        if (!held || !ran.get()) {
            return render(
                    clusterId, "A review of this cluster is already running. Its result will appear when it finishes.");
        }
        return render(clusterId, null);
    }

    /** The scheduled pass: every cluster this replica owns, under its lock, never throwing. */
    public void reviewAll() {
        for (RegisteredCluster cluster : clusters.owned()) {
            if (!ClusterFeatureIds.ARTEMIS.equals(kinds.systemId(cluster.getId()))) {
                // The review reads Artemis brokers only; a cluster of another system has nothing to review.
                continue;
            }
            try {
                lock.runIfHeld(cluster.getId(), ClusterLock.Scope.SETUP_REVIEW, () -> review(cluster.getId()));
            } catch (RuntimeException e) {
                log.warn("Setup review of cluster {} failed: {}", cluster.getId(), e.toString());
            }
        }
    }

    void review(UUID clusterId) {
        long started = System.nanoTime();
        List<NodeRead> reads = new ArrayList<>();
        for (ClusterNode node : clusters.nodes(clusterId)) {
            boolean live = Boolean.TRUE.equals(node.getActive());
            if (node.getManagementUrl() == null) {
                reads.add(NodeRead.unreadable(
                        node.getId(),
                        node.getName(),
                        node.getNativeNodeId(),
                        live,
                        false,
                        "Rahdar has no management URL for this node."));
                continue;
            }
            reads.add(reader.read(artemisNodes.on(clusterId, node.getId()), node));
        }
        SetupRules.Result result = SetupRules.evaluate(reads, mapper);
        long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        store.persist(clusterId, reads, result, Instant.now(), millis);
        hub.publish(clusterId, TOPIC);
    }

    /** An acceptance as a change to it saw it. */
    record Acceptance(String reason, String acceptedBy, Instant createdAt, Instant expiresAt) {}

    /**
     * What the gate holds of accepting a finding as a known risk.
     *
     * @param severity how bad the finding was when this was asked for; a worse one is another decision
     * @param before the acceptance this replaces, or null
     */
    record SetupRiskAcceptParams(
            UUID clusterId,
            String code,
            String subject,
            String title,
            String severity,
            String reason,
            Instant expiresAt,
            Acceptance before) {}

    /** What the gate holds of taking an acceptance back. */
    record SetupRiskRevokeParams(UUID clusterId, String code, String subject, Acceptance before) {}

    private record Pinned(String severity, Acceptance acceptance) {}

    public SetupReviewView accept(UUID clusterId, AcceptRiskRequest request) {
        return gatedAccept(planAccept(clusterId, request));
    }

    public SetupReviewView revoke(UUID clusterId, String code, String subject) {
        return gatedRevoke(planRevoke(clusterId, code, subject));
    }

    /** What {@link #accept} would change, once the caller is known to decide on alerts. */
    SetupRiskAcceptParams planAccept(UUID clusterId, AcceptRiskRequest request) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_WRITE);
        SetupFindingEntity finding = findings.findById(new FindingKey(clusterId, request.code(), request.subject()))
                .orElseThrow(() -> new NotFoundException("setup finding", request.code()));
        requireFuture(request.expiresAt());
        return new SetupRiskAcceptParams(
                clusterId,
                finding.getCode(),
                finding.getSubject(),
                mapper.readValue(finding.getFinding(), Finding.class).title(),
                finding.getSeverity(),
                request.reason().trim(),
                request.expiresAt(),
                acceptanceNow(clusterId, request.code(), request.subject()));
    }

    /** What {@link #revoke} would change, once the caller is known to decide on alerts. */
    SetupRiskRevokeParams planRevoke(UUID clusterId, String code, String subject) {
        clusterAccess.requireCluster(clusterId, AlertPermissions.ALERT_WRITE);
        Acceptance before = acceptanceNow(clusterId, code, subject);
        if (before == null) {
            throw new NotFoundException("risk acceptance", code);
        }
        return new SetupRiskRevokeParams(clusterId, code, subject, before);
    }

    /** The finding's severity and acceptance now, for the gate, as the caller who must decide on alerts. */
    String stateNow(SetupRiskAcceptParams p) {
        clusterAccess.requireCluster(p.clusterId(), AlertPermissions.ALERT_WRITE);
        return SeenState.key(new Pinned(
                findings.findById(new FindingKey(p.clusterId(), p.code(), p.subject()))
                        .map(SetupFindingEntity::getSeverity)
                        .orElse(null),
                acceptanceNow(p.clusterId(), p.code(), p.subject())));
    }

    /** The acceptance now, for the gate, as the caller who must decide on alerts. */
    String stateNow(SetupRiskRevokeParams p) {
        clusterAccess.requireCluster(p.clusterId(), AlertPermissions.ALERT_WRITE);
        return SeenState.key(acceptanceNow(p.clusterId(), p.code(), p.subject()));
    }

    /** Runs an approved acceptance as its requester. */
    void replay(SetupRiskAcceptParams p) {
        clusterAccess.requireCluster(p.clusterId(), AlertPermissions.ALERT_WRITE);
        gatedAccept(p);
    }

    /** Runs an approved revocation as its requester. */
    void replay(SetupRiskRevokeParams p) {
        clusterAccess.requireCluster(p.clusterId(), AlertPermissions.ALERT_WRITE);
        gatedRevoke(p);
    }

    /** What a finding is about, for a sentence an operator reads: a node's name, or the cluster. */
    String subjectLabel(UUID clusterId, String subject) {
        return labels(clusterId).getOrDefault(subject, subject);
    }

    @Gated("setup-risk.accept")
    private SetupReviewView gatedAccept(SetupRiskAcceptParams p) {
        return gate.run(Operation.of(p), () -> {
            Actor actor = actorResolver.resolve();
            AuditEvent event = audit.begin(
                    actor,
                    "ACCEPT_SETUP_RISK",
                    "SETUP_FINDING",
                    p.code() + " on " + p.subject(),
                    p.clusterId(),
                    null,
                    p.expiresAt() == null
                            ? Map.of(REASON, p.reason())
                            : Map.of(
                                    REASON,
                                    p.reason(),
                                    "expiresAt",
                                    p.expiresAt().toString()),
                    false);
            changes.run(event, () -> {
                // Locks the finding: there may be no acceptance yet to lock.
                SetupFindingEntity finding = findings.findWithLockByClusterIdAndCodeAndSubject(
                                p.clusterId(), p.code(), p.subject())
                        .orElseThrow(() -> new NotFoundException("setup finding", p.code()));
                SeenState.requireSame(
                        new Pinned(p.severity(), p.before()),
                        new Pinned(finding.getSeverity(), acceptanceNow(p.clusterId(), p.code(), p.subject())));
                requireFuture(p.expiresAt());
                return acceptances.save(new SetupFindingAcceptanceEntity(
                        p.clusterId(),
                        p.code(),
                        p.subject(),
                        p.reason(),
                        actor.displayName(),
                        Instant.now(),
                        p.expiresAt()));
            });
            hub.publish(p.clusterId(), TOPIC);
            return render(p.clusterId(), null);
        });
    }

    @Gated("setup-risk.revoke")
    private SetupReviewView gatedRevoke(SetupRiskRevokeParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = audit.begin(
                    actorResolver.resolve(),
                    "REVOKE_SETUP_RISK",
                    "SETUP_FINDING",
                    p.code() + " on " + p.subject(),
                    p.clusterId(),
                    null,
                    Map.of("acceptedBy", p.before().acceptedBy()),
                    false);
            changes.run(event, () -> {
                SetupFindingAcceptanceEntity acceptance = acceptances
                        .findWithLockByClusterIdAndCodeAndSubject(p.clusterId(), p.code(), p.subject())
                        .orElseThrow(() -> new NotFoundException("risk acceptance", p.code()));
                SeenState.requireSame(p.before(), seen(acceptance));
                acceptances.delete(acceptance);
                return acceptance;
            });
            hub.publish(p.clusterId(), TOPIC);
            return render(p.clusterId(), null);
        });
    }

    private static void requireFuture(Instant expiresAt) {
        if (expiresAt != null && !expiresAt.isAfter(Instant.now())) {
            throw new IllegalArgumentException("expiresAt: must be in the future");
        }
    }

    private Acceptance acceptanceNow(UUID clusterId, String code, String subject) {
        return acceptances
                .findById(new FindingKey(clusterId, code, subject))
                .map(SetupReviewService::seen)
                .orElse(null);
    }

    private static Acceptance seen(SetupFindingAcceptanceEntity a) {
        return new Acceptance(a.getReason(), a.getAcceptedBy(), a.getCreatedAt(), a.getExpiresAt());
    }

    private Map<String, String> labels(UUID clusterId) {
        Map<String, String> labels = new HashMap<>();
        for (ClusterNode node : clusters.nodes(clusterId)) {
            labels.put("node:" + node.getId(), node.getName());
        }
        labels.put(SetupRules.CLUSTER, "cluster");
        return labels;
    }

    private SetupReviewView render(UUID clusterId, String notice) {
        SetupReviewEntity review = reviews.findById(clusterId).orElse(null);
        Map<String, String> labels = labels(clusterId);

        Map<FindingKey, SetupFindingAcceptanceEntity> accepted = new HashMap<>();
        for (SetupFindingAcceptanceEntity a : acceptances.findByClusterId(clusterId)) {
            accepted.put(new FindingKey(clusterId, a.getCode(), a.getSubject()), a);
        }
        Instant now = Instant.now();
        List<SetupFindingView> views = new ArrayList<>();
        Tally tally = new Tally();
        for (SetupFindingEntity row : findings.findByClusterId(clusterId)) {
            Finding f = mapper.readValue(row.getFinding(), Finding.class);
            AcceptanceView acceptance =
                    acceptanceView(accepted.get(new FindingKey(clusterId, row.getCode(), row.getSubject())), now);
            tally.count(f.severity(), acceptance != null && acceptance.active());
            views.add(findingView(f, row, review, labels, acceptance));
        }
        views.sort(Comparator.comparing((SetupFindingView v) -> Severity.valueOf(v.severity()))
                .thenComparing(SetupFindingView::category)
                .thenComparing(SetupFindingView::code)
                .thenComparing(SetupFindingView::subjectLabel));

        List<ReviewedNodeView> nodes = new ArrayList<>();
        List<NotAssessedView> notAssessed = new ArrayList<>();
        if (review != null) {
            nodes.addAll(reviewedNodes(review));
            notAssessed.addAll(notAssessedViews(review, labels));
        }
        return new SetupReviewView(
                clusterId,
                review == null ? null : review.getReviewedAt(),
                review == null ? 0 : review.getDurationMs(),
                review == null ? 0 : review.getNodesTotal(),
                review == null ? 0 : review.getNodesReviewed(),
                review != null && review.isClusterEvaluated(),
                nodes,
                views,
                notAssessed,
                new SeverityCountsView(tally.critical, tally.warning, tally.info),
                tally.accepted,
                SetupRules.CODES.size(),
                notice);
    }

    /** How many findings stand at each severity, and how many an active acceptance has set aside. */
    private static final class Tally {
        int critical;
        int warning;
        int info;
        int accepted;

        void count(Severity severity, boolean acceptedActive) {
            if (acceptedActive) {
                accepted++;
                return;
            }
            switch (severity) {
                case CRITICAL -> critical++;
                case WARNING -> warning++;
                case INFO -> info++;
            }
        }
    }

    private static AcceptanceView acceptanceView(SetupFindingAcceptanceEntity a, Instant now) {
        if (a == null) {
            return null;
        }
        return new AcceptanceView(
                a.getReason(), a.getAcceptedBy(), a.getCreatedAt(), a.getExpiresAt(), a.activeAt(now));
    }

    private static SetupFindingView findingView(
            Finding f,
            SetupFindingEntity row,
            SetupReviewEntity review,
            Map<String, String> labels,
            AcceptanceView acceptance) {
        return new SetupFindingView(
                f.code(),
                f.category().name(),
                f.severity().name(),
                f.subject(),
                labels.getOrDefault(f.subject(), f.subject()),
                f.title(),
                f.impact(),
                f.evidence().stream()
                        .map(e -> new EvidenceView(e.node(), e.key(), e.value()))
                        .toList(),
                f.recommendation(),
                f.snippet(),
                f.caveats(),
                f.appliable(),
                row.getFirstSeenAt(),
                row.getLastSeenAt(),
                review != null && row.getLastSeenAt().isBefore(review.getReviewedAt()),
                acceptance);
    }

    private List<ReviewedNodeView> reviewedNodes(SetupReviewEntity review) {
        return mapper.readValue(review.getNodes(), new TypeReference<List<Map<String, Object>>>() {}).stream()
                .map(n -> new ReviewedNodeView(
                        UUID.fromString(String.valueOf(n.get("nodeId"))),
                        String.valueOf(n.get("nodeName")),
                        Boolean.TRUE.equals(n.get("live")),
                        Boolean.TRUE.equals(n.get("reviewed")),
                        n.get(REASON) == null ? null : String.valueOf(n.get(REASON))))
                .toList();
    }

    private List<NotAssessedView> notAssessedViews(SetupReviewEntity review, Map<String, String> labels) {
        return mapper.readValue(review.getNotAssessed(), new TypeReference<List<NotAssessed>>() {}).stream()
                .map(na -> new NotAssessedView(
                        na.code(), na.subject(), labels.getOrDefault(na.subject(), na.subject()), na.reason()))
                .toList();
    }
}
