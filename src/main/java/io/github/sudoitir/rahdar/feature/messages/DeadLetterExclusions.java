package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionEntity.Key;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionRepository;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingRepository;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterExclusion;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterExclusionRequest;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Topics an operator keeps out of the dead-letter list although a naming rule matches them or a broker declares them
 * (ADR-0273). An exclusion is a statement, audited as {@code DEAD_LETTER_EXCLUDE} and {@code DEAD_LETTER_INCLUDE}; it
 * never touches a topic. A mapped topic cannot be excluded, and mapping an excluded topic lifts its exclusion.
 */
@Service
@RequiredArgsConstructor
public class DeadLetterExclusions {

    static final String EXCLUDE = "DEAD_LETTER_EXCLUDE";
    static final String INCLUDE = "DEAD_LETTER_INCLUDE";

    private final DeadLetterExclusionRepository exclusions;
    private final DeadLetterMappingRepository mappings;
    private final DeadLetterConventions conventions;
    private final ClusterAccessGuard access;
    private final ActorResolver actors;
    private final AuditService audit;
    private final ClusterKinds kinds;
    private final PermissionResolver permissions;
    private final OperationGate gate;
    private final AuditedChange changes;

    /** The cluster's excluded topics by name, among those the caller may read. */
    @Transactional(readOnly = true)
    public List<DeadLetterExclusion> list(UUID clusterId) {
        access.requireVisible(clusterId);
        conventions.requireApplicable(clusterId);
        ResourceFilter readable = permissions.filter(clusterId, ResourceType.DESTINATION);
        return exclusions.findByCluster(clusterId).stream()
                .map(DeadLetterExclusions::view)
                .filter(e -> readable.readable(e.name()))
                .sorted(Comparator.comparing(DeadLetterExclusion::name))
                .toList();
    }

    /** The excluded topics' canonical ids, for the dead-letter view and the header check; no permission check. */
    @Transactional(readOnly = true)
    public Set<String> excluded(UUID clusterId) {
        Set<String> out = new HashSet<>();
        exclusions.findByCluster(clusterId).forEach(e -> out.add(e.getTopic()));
        return out;
    }

    /** How many topics are excluded, whoever may read them. */
    @Transactional(readOnly = true)
    public int count(UUID clusterId) {
        return (int) exclusions.countByCluster(clusterId);
    }

    /**
     * What the gate holds of keeping a topic out of the list, or of listing it again.
     *
     * @param exclude true keeps it out; the topic is in the other state when this is asked for
     */
    record DeadLetterExclusionParams(UUID clusterId, String topic, boolean exclude) {

        String topicName() {
            return ResourceId.parse(topic).name();
        }
    }

    /** Keeps the topic out of the list. Excluding an excluded topic changes nothing and is not audited again. */
    public DeadLetterExclusion exclude(UUID clusterId, DeadLetterExclusionRequest request) {
        DeadLetterExclusionParams p = planExclude(clusterId, request.topic());
        return exclusions
                .findById(new Key(clusterId, p.topic()))
                .map(DeadLetterExclusions::view)
                .orElseGet(() -> gated(p));
    }

    /** Lists the topic again where a rule or a broker names it. */
    public void include(UUID clusterId, String topicId) {
        gated(planInclude(clusterId, topicId));
    }

    /** What {@link #exclude} would change, once the caller is known to manage the topic. */
    DeadLetterExclusionParams planExclude(UUID clusterId, String topicId) {
        ResourceId topic = managed(clusterId, topicId);
        requireNotMapped(clusterId, topic.format());
        return new DeadLetterExclusionParams(clusterId, topic.format(), true);
    }

    /** What {@link #include} would change, once the caller is known to manage the topic. */
    DeadLetterExclusionParams planInclude(UUID clusterId, String topicId) {
        ResourceId topic = managed(clusterId, topicId);
        require(clusterId, topic.format());
        return new DeadLetterExclusionParams(clusterId, topic.format(), false);
    }

    /** Whether the topic is listed, excluded or mapped now, for the gate, as the caller who must manage it. */
    String stateNow(DeadLetterExclusionParams p) {
        managed(p.clusterId(), p.topic());
        return (exclusions.existsById(new Key(p.clusterId(), p.topic())) ? "excluded" : "listed")
                + (mappings.findByClusterIdAndDeadLetter(p.clusterId(), p.topic())
                                .isPresent()
                        ? "|mapped"
                        : "");
    }

    /** Runs an approved change as its requester. */
    void replay(DeadLetterExclusionParams p) {
        managed(p.clusterId(), p.topic());
        gated(p);
    }

    @Gated("dead-letter-exclusion.change")
    private DeadLetterExclusion gated(DeadLetterExclusionParams p) {
        return gate.run(Operation.of(p), () -> {
            AuditEvent event = audit.begin(
                    actors.resolve(),
                    p.exclude() ? EXCLUDE : INCLUDE,
                    "DESTINATION",
                    p.topicName(),
                    p.clusterId(),
                    null,
                    Map.of("topic", p.topic()),
                    false);
            String author = actors.resolve().displayName();
            return changes.run(event, () -> p.exclude() ? insert(p, author) : remove(p));
        });
    }

    private DeadLetterExclusion insert(DeadLetterExclusionParams p, String author) {
        requireNotMapped(p.clusterId(), p.topic());
        return view(exclusions.save(new DeadLetterExclusionEntity(p.clusterId(), p.topic(), author)));
    }

    private DeadLetterExclusion remove(DeadLetterExclusionParams p) {
        DeadLetterExclusionEntity row = require(p.clusterId(), p.topic());
        exclusions.delete(row);
        return view(row);
    }

    private DeadLetterExclusionEntity require(UUID clusterId, String topic) {
        return exclusions
                .findById(new Key(clusterId, topic))
                .orElseThrow(() -> new NotFoundException("dead-letter exclusion", topic));
    }

    private void requireNotMapped(UUID clusterId, String topic) {
        if (mappings.findByClusterIdAndDeadLetter(clusterId, topic).isPresent()) {
            throw new ConflictException(
                    MessagesProblems.DEAD_LETTER_TOPIC_MAPPED,
                    "That topic is mapped by an operator. Remove the mapping first.");
        }
    }

    /** The topic, once the caller is known to manage it, on a cluster that names dead letters by rule. */
    private ResourceId managed(UUID clusterId, String topicId) {
        access.requireVisible(clusterId);
        conventions.requireApplicable(clusterId);
        ResourceId topic = topic(clusterId, topicId);
        access.requireResource(clusterId, ResourceRef.destination(topic.name()), MessagePermissions.DEAD_LETTER_MANAGE);
        return topic;
    }

    /** The id must parse and name a log; whether the topic still exists is not asked. */
    private ResourceId topic(UUID clusterId, String text) {
        ResourceId id;
        try {
            id = ResourceId.parse(text);
        } catch (RuntimeException _) {
            throw new DeadLetterMappingException(MessagesProblems.UNKNOWN_TOPIC, "topic", "That is not a topic id.");
        }
        if (!kinds.partitioned(clusterId, id.kind().value())) {
            throw new DeadLetterMappingException(
                    MessagesProblems.NOT_A_LOG, "topic", "That resource is not a topic: it is not a log.");
        }
        return id;
    }

    private static DeadLetterExclusion view(DeadLetterExclusionEntity e) {
        return new DeadLetterExclusion(
                e.getTopic(), ResourceId.parse(e.getTopic()).name(), e.getCreatedBy(), e.getCreatedAt());
    }
}
