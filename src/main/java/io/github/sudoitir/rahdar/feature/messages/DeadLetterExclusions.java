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
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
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

    /** Keeps the topic out of the list. Excluding an excluded topic changes nothing and is not audited again. */
    @Transactional
    public DeadLetterExclusion exclude(UUID clusterId, DeadLetterExclusionRequest request) {
        conventions.requireApplicable(clusterId);
        ResourceId topic = topic(clusterId, request.topic());
        access.requireResource(clusterId, ResourceRef.destination(topic.name()), MessagePermissions.DEAD_LETTER_MANAGE);
        if (mappings.findByClusterIdAndDeadLetter(clusterId, topic.format()).isPresent()) {
            throw new ConflictException(
                    MessagesProblems.DEAD_LETTER_TOPIC_MAPPED,
                    "That topic is mapped by an operator. Remove the mapping first.");
        }
        return exclusions
                .findById(new Key(clusterId, topic.format()))
                .map(DeadLetterExclusions::view)
                .orElseGet(() -> insert(clusterId, topic));
    }

    private DeadLetterExclusion insert(UUID clusterId, ResourceId topic) {
        AuditEvent event = audit.begin(
                actors.resolve(),
                EXCLUDE,
                "DESTINATION",
                topic.name(),
                clusterId,
                null,
                Map.of("topic", topic.format()),
                false);
        try {
            DeadLetterExclusion saved = view(exclusions.save(new DeadLetterExclusionEntity(
                    clusterId, topic.format(), actors.resolve().displayName())));
            audit.succeed(event, 1);
            return saved;
        } catch (RuntimeException e) {
            audit.fail(event, e.getClass().getSimpleName());
            throw e;
        }
    }

    /** Lists the topic again where a rule or a broker names it. */
    @Transactional
    public void include(UUID clusterId, String topicId) {
        conventions.requireApplicable(clusterId);
        ResourceId topic = topic(clusterId, topicId);
        access.requireResource(clusterId, ResourceRef.destination(topic.name()), MessagePermissions.DEAD_LETTER_MANAGE);
        DeadLetterExclusionEntity row = exclusions
                .findById(new Key(clusterId, topic.format()))
                .orElseThrow(() -> new NotFoundException("dead-letter exclusion", topic.format()));
        AuditEvent event = audit.begin(
                actors.resolve(),
                INCLUDE,
                "DESTINATION",
                topic.name(),
                clusterId,
                null,
                Map.of("topic", topic.format()),
                false);
        try {
            exclusions.delete(row);
            audit.succeed(event, 1);
        } catch (RuntimeException e) {
            audit.fail(event, e.getClass().getSimpleName());
            throw e;
        }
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
