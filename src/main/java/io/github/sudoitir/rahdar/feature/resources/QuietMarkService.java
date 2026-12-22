package io.github.sudoitir.rahdar.feature.resources;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkRequest;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkView;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.InvalidResourceIdException;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarkChanges;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks.Mark;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * An operator says of one subscription how many messages may wait there while nobody is attached (ADR-0299): a
 * statement, audited as {@code SUBSCRIPTION_MARK_QUIET} and {@code SUBSCRIPTION_UNMARK_QUIET}, that never touches the
 * broker and needs no answer from it. What it does to a verdict is for {@code UnattendedQueues}.
 */
@Service
@RequiredArgsConstructor
public class QuietMarkService {

    static final String MARK = "SUBSCRIPTION_MARK_QUIET";
    static final String UNMARK = "SUBSCRIPTION_UNMARK_QUIET";

    private final QuietMarks marks;
    private final QueueSnapshots snapshots;
    private final ClusterDirectory nodes;
    private final ClusterKinds kinds;
    private final ClusterAccessGuard access;
    private final ActorResolver actors;
    private final AuditService audit;
    private final OperationGate gate;
    private final AuditedChange changes;
    private final QuietMarkChanges announcements;

    /** What a mark says, without who said it and when: saying the same again changes nothing. */
    record Said(long quietUpTo, String note) {

        static Said of(Mark mark) {
            return mark == null ? null : new Said(mark.quietUpTo(), mark.note());
        }
    }

    /**
     * What the gate holds of a change to a subscription's mark.
     *
     * @param subscription the subscription's canonical id
     * @param before the mark there is, or null when there is none
     * @param after the mark afterwards, or null when it is removed
     */
    record QuietMarkParams(UUID clusterId, String subscription, Said before, Said after) {

        /** As it is written in the id, so that two queues of one name are told apart. */
        String subject() {
            return ResourceIds.subjectOf(ResourceId.parse(subscription));
        }
    }

    /** Marks the subscription, in place of the mark it had. The same mark again changes nothing and is not audited. */
    public QuietMarkView mark(UUID clusterId, String kind, String path, QuietMarkRequest request) {
        QuietMarkParams p = planMark(clusterId, kind, path, request);
        if (p.after().equals(p.before())) {
            return QuietMarkView.of(now(p));
        }
        return gated(p);
    }

    /** Leaves the subscription to what the broker's settings say of it. */
    public void unmark(UUID clusterId, String kind, String path) {
        gated(planUnmark(clusterId, kind, path));
    }

    /** What {@link #mark} would change, once the caller is known to manage a subscription the cluster has. */
    QuietMarkParams planMark(UUID clusterId, String kind, String path, QuietMarkRequest request) {
        ResourceId id = managed(clusterId, kind, path);
        requireExists(clusterId, id);
        String note = request.note() == null || request.note().isBlank()
                ? null
                : request.note().strip();
        return new QuietMarkParams(
                clusterId, id.format(), Said.of(markOf(clusterId, id)), new Said(request.quietUpTo(), note));
    }

    /** What {@link #unmark} would change. The subscription may be gone: its mark outlives it. */
    QuietMarkParams planUnmark(UUID clusterId, String kind, String path) {
        ResourceId id = managed(clusterId, kind, path);
        Mark mark = markOf(clusterId, id);
        if (mark == null) {
            throw new NotFoundException("quiet mark of", id.format());
        }
        return new QuietMarkParams(clusterId, id.format(), Said.of(mark), null);
    }

    /** What the change does, and the mark there is now, as the caller who must manage the subscription. */
    Effect effectOf(QuietMarkParams p) {
        managed(p);
        String detail = "Only what its missing consumers mean changes. The subscription is not touched.";
        return new Effect(1, "marks", SeenState.key(Said.of(now(p))), detail);
    }

    /** Runs an approved change as its requester. */
    void replay(QuietMarkParams p) {
        managed(p);
        gated(p);
    }

    @Gated("subscription.quiet-mark")
    private QuietMarkView gated(QuietMarkParams p) {
        return gate.run(Operation.of(p), () -> {
            ResourceId id = ResourceId.parse(p.subscription());
            Actor actor = actors.resolve();
            AuditEvent event = audit.begin(
                    actor,
                    p.after() == null ? UNMARK : MARK,
                    "SUBSCRIPTION",
                    ownerName(p.clusterId(), id),
                    p.clusterId(),
                    null,
                    audited(p),
                    false);
            QuietMarkView view = changes.run(event, () -> write(p, actor.displayName()));
            announcements.announce(p.clusterId());
            return view;
        });
    }

    private QuietMarkView write(QuietMarkParams p, String author) {
        String subject = p.subject();
        SeenState.requireSame(
                p.before(), Said.of(marks.locked(p.clusterId(), subject).orElse(null)));
        if (p.after() == null) {
            marks.remove(p.clusterId(), subject);
            return null;
        }
        Said after = p.after();
        if (p.before() == null) {
            return QuietMarkView.of(marks.putFirst(p.clusterId(), subject, after.quietUpTo(), after.note(), author)
                    .orElseThrow(SeenState::stale));
        }
        return QuietMarkView.of(marks.put(p.clusterId(), subject, after.quietUpTo(), after.note(), author));
    }

    private static Map<String, Object> audited(QuietMarkParams p) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("subscription", p.subscription());
        params.put("before", p.before());
        params.put("after", p.after());
        return params;
    }

    private Mark now(QuietMarkParams p) {
        return markOf(p.clusterId(), ResourceId.parse(p.subscription()));
    }

    private Mark markOf(UUID clusterId, ResourceId id) {
        return marks.of(clusterId).get(ResourceIds.subjectOf(id));
    }

    private void managed(QuietMarkParams p) {
        access.requireVisible(p.clusterId());
        requireUpdate(p.clusterId(), ResourceId.parse(p.subscription()));
    }

    /** The subscription, once the caller is known to manage it. */
    private ResourceId managed(UUID clusterId, String kind, String path) {
        access.requireVisible(clusterId);
        ResourceId id = ResourceIds.parse(kind, path);
        if (kinds.registered(clusterId).stream()
                .noneMatch(k -> k.id().equals(id.kind()) && k.resourceClass() == ResourceClass.SUBSCRIPTION)) {
            throw new InvalidResourceIdException("This cluster has no kind of subscription '" + id.kind() + "'.");
        }
        requireUpdate(clusterId, id);
        return id;
    }

    private void requireUpdate(UUID clusterId, ResourceId id) {
        access.requireResource(
                clusterId, ResourceRef.subscription(ownerName(clusterId, id)), ResourcePermissions.SUBSCRIPTION_UPDATE);
    }

    private String ownerName(UUID clusterId, ResourceId id) {
        List<KindInfo> catalogue = kinds.registered(clusterId);
        return ResourceIds.ownerName(catalogue, id);
    }

    /** By its last reading, so a mark can be made while no broker answers. */
    private void requireExists(UUID clusterId, ResourceId id) {
        List<UUID> nodeIds =
                nodes.nodes(clusterId).stream().map(ClusterNode::getId).toList();
        if (snapshots.named(nodeIds, List.of(ResourceIds.subjectOf(id))).isEmpty()) {
            throw new NotFoundException("subscription", id.format());
        }
    }
}
