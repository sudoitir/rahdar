package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionEntity.Key;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterExclusionRepository;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingRepository;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMapping;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMappingRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterWatermark;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.audit.AuditedChange;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * An operator's mapping of a dead-letter topic to the topics it collects for, and the re-drive watermark kept with it
 * (ADR-0242, amended by ADR-0273). A mapping is a statement, audited as {@code DEAD_LETTER_MAP}; removing it never
 * touches a topic. Its origins may be empty: a re-drive then resolves records from their headers alone. A topic a
 * naming rule matches is listed without a mapping and is never read as one; mapping a topic lifts its exclusion.
 */
@Service
@RequiredArgsConstructor
public class DeadLetterMappings {

    static final String MAP = "DEAD_LETTER_MAP";
    static final String UNMAP = "DEAD_LETTER_UNMAP";

    private final DeadLetterMappingRepository mappings;
    private final DeadLetterExclusionRepository exclusions;
    private final ClusterAccessGuard access;
    private final ActorResolver actors;
    private final AuditService audit;
    private final ClusterKinds kinds;
    private final SystemExtensions extensions;
    private final OperationGate gate;
    private final AuditedChange changes;

    @Transactional(readOnly = true)
    public List<DeadLetterMapping> list(UUID clusterId) {
        access.requireVisible(clusterId);
        return mappings.findByClusterIdOrderByDeadLetterAsc(clusterId).stream()
                .map(DeadLetterMappings::view)
                .toList();
    }

    /** The mappings as entities, for the dead-letter view and a re-drive; the caller has checked visibility. */
    @Transactional(readOnly = true)
    public List<DeadLetterMappingEntity> entities(UUID clusterId) {
        return mappings.findByClusterIdOrderByDeadLetterAsc(clusterId);
    }

    /** What a re-drive needs of a dead-letter topic's mapping, without the persistence type. */
    public record Mapped(String deadLetter, List<String> origins, Map<String, Long> redrivenThrough) {

        /** The only origin topic, when there is exactly one; a mapping of several resolves no record by itself. */
        public Optional<String> singleOrigin() {
            return origins.size() == 1 ? Optional.of(origins.getFirst()) : Optional.empty();
        }

        public long watermark(int partition) {
            return redrivenThrough.getOrDefault(String.valueOf(partition), 0L);
        }
    }

    /** The mapping of the dead-letter topic (a canonical id), when an operator made one. */
    @Transactional(readOnly = true)
    public Optional<Mapped> mappingOf(UUID clusterId, String deadLetter) {
        return mappings.findByClusterIdAndDeadLetter(clusterId, deadLetter)
                .map(m ->
                        new Mapped(m.getDeadLetter(), List.copyOf(m.getOrigins()), Map.copyOf(m.getRedrivenThrough())));
    }

    /** A mapping as a change to it saw it. The re-drive watermark is left out: it moves while a request waits. */
    record Seen(UUID mappingId, List<String> origins) {}

    /**
     * What the gate holds of a change to a dead-letter topic's mapping.
     *
     * @param before the mapping there is, or null when there is none
     * @param origins the topics it collects for afterwards, or null when the mapping is removed
     * @param excluded whether the topic is kept out of the list now, which mapping it ends
     */
    record DeadLetterMappingParams(
            UUID clusterId, String deadLetter, Seen before, List<String> origins, boolean excluded) {

        static DeadLetterMappingParams removal(DeadLetterMappingEntity mapping) {
            return new DeadLetterMappingParams(
                    mapping.getClusterId(), mapping.getDeadLetter(), seen(mapping), null, false);
        }

        boolean removes() {
            return origins == null;
        }

        String topicName() {
            return ResourceId.parse(deadLetter).name();
        }
    }

    /** Maps the dead-letter topic to its origin topics, replacing the earlier mapping of the same topic. */
    public DeadLetterMapping put(UUID clusterId, DeadLetterMappingRequest request) {
        return gated(planPut(clusterId, request));
    }

    /** Removes the mapping. The topic and its records are not touched. */
    public void delete(UUID clusterId, UUID mappingId) {
        gated(planDelete(clusterId, mappingId));
    }

    /** What {@link #put} would change, once the caller is known to manage the topic. */
    DeadLetterMappingParams planPut(UUID clusterId, DeadLetterMappingRequest request) {
        ResourceId deadLetter = parsed(request.deadLetter(), "deadLetter");
        requireManage(clusterId, deadLetter);
        requireLog(clusterId, deadLetter, "deadLetter");
        List<String> origins = new ArrayList<>();
        List<String> requested = request.originsOrEmpty();
        for (int i = 0; i < requested.size(); i++) {
            String field = "origins[" + i + "]";
            ResourceId origin = parsed(requested.get(i), field);
            requireLog(clusterId, origin, field);
            if (!origins.contains(origin.format())) {
                origins.add(origin.format());
            }
        }
        return new DeadLetterMappingParams(
                clusterId,
                deadLetter.format(),
                seenNow(clusterId, deadLetter.format()),
                List.copyOf(origins),
                exclusions.existsById(new Key(clusterId, deadLetter.format())));
    }

    /** What {@link #delete} would change, once the caller is known to manage the topic. */
    DeadLetterMappingParams planDelete(UUID clusterId, UUID mappingId) {
        DeadLetterMappingEntity mapping = mappings.findById(mappingId)
                .filter(m -> m.getClusterId().equals(clusterId))
                .orElseThrow(() -> new NotFoundException("dead-letter mapping", mappingId));
        requireManage(clusterId, ResourceId.parse(mapping.getDeadLetter()));
        return DeadLetterMappingParams.removal(mapping);
    }

    /** The mapping there is now, for the gate, as the caller who must manage the topic. */
    String stateNow(DeadLetterMappingParams p) {
        requireManage(p.clusterId(), ResourceId.parse(p.deadLetter()));
        return SeenState.key(seenNow(p.clusterId(), p.deadLetter()))
                + (!p.removes() && exclusions.existsById(new Key(p.clusterId(), p.deadLetter())) ? "|excluded" : "");
    }

    /** Runs an approved change as its requester. */
    void replay(DeadLetterMappingParams p) {
        ResourceId deadLetter = ResourceId.parse(p.deadLetter());
        requireManage(p.clusterId(), deadLetter);
        if (!p.removes()) {
            requireLog(p.clusterId(), deadLetter, "deadLetter");
        }
        gated(p);
    }

    @Gated("dead-letter-mapping.change")
    private DeadLetterMapping gated(DeadLetterMappingParams p) {
        return gate.run(Operation.of(p), () -> p.removes() ? remove(p) : save(p));
    }

    private DeadLetterMapping remove(DeadLetterMappingParams p) {
        AuditEvent event = begin(UNMAP, p, Map.of("deadLetter", p.deadLetter()));
        return changes.run(event, () -> {
            DeadLetterMappingEntity mapping = mappings.findWithLockByClusterIdAndDeadLetter(
                            p.clusterId(), p.deadLetter())
                    .orElse(null);
            SeenState.requireSame(p.before(), seen(mapping));
            mappings.delete(mapping);
            return view(mapping);
        });
    }

    /** The mapping as saved, and the audit event of the exclusion it ended, if it ended one. */
    private record Saved(DeadLetterMapping mapping, AuditEvent included) {}

    private DeadLetterMapping save(DeadLetterMappingParams p) {
        AuditEvent event = begin(MAP, p, Map.of("deadLetter", p.deadLetter(), "origins", p.origins()));
        String author = actors.resolve().displayName();
        Saved saved = changes.run(
                event,
                () -> {
                    DeadLetterMappingEntity existing = mappings.findWithLockByClusterIdAndDeadLetter(
                                    p.clusterId(), p.deadLetter())
                            .orElse(null);
                    SeenState.requireSame(p.before(), seen(existing));
                    DeadLetterMappingEntity entity = existing != null
                            ? existing
                            : new DeadLetterMappingEntity(p.clusterId(), p.deadLetter(), p.origins(), author);
                    entity.origins(p.origins());
                    return new Saved(view(mappings.save(entity)), liftExclusion(p));
                },
                _ -> p.origins().size());
        if (saved.included() != null) {
            audit.succeed(saved.included(), 1);
        }
        return saved.mapping();
    }

    /**
     * A mapped topic is listed as the operator's, so an exclusion of it goes, audited as an inclusion. The event is
     * begun inside the transaction, which fails it when it rolls back.
     */
    private AuditEvent liftExclusion(DeadLetterMappingParams p) {
        Key key = new Key(p.clusterId(), p.deadLetter());
        if (!exclusions.existsById(key)) {
            return null;
        }
        AuditEvent event = begin(DeadLetterExclusions.INCLUDE, p, Map.of("topic", p.deadLetter(), "reason", "mapped"));
        exclusions.deleteById(key);
        return event;
    }

    private AuditEvent begin(String action, DeadLetterMappingParams p, Map<String, ?> params) {
        return audit.begin(actors.resolve(), action, "DESTINATION", p.topicName(), p.clusterId(), null, params, false);
    }

    private Seen seenNow(UUID clusterId, String deadLetter) {
        return seen(mappings.findByClusterIdAndDeadLetter(clusterId, deadLetter).orElse(null));
    }

    private static Seen seen(DeadLetterMappingEntity mapping) {
        return mapping == null ? null : new Seen(mapping.getId(), List.copyOf(mapping.getOrigins()));
    }

    private void requireManage(UUID clusterId, ResourceId deadLetter) {
        access.requireResource(
                clusterId, ResourceRef.destination(deadLetter.name()), MessagePermissions.DEAD_LETTER_MANAGE);
    }

    /** Raises the re-drive watermark of the dead-letter topic's mapping; no mapping, no watermark to keep. */
    @Transactional
    public void redriven(UUID clusterId, String deadLetter, Map<Integer, Long> throughOffsets) {
        mappings.findByClusterIdAndDeadLetter(clusterId, deadLetter).ifPresent(mapping -> {
            throughOffsets.forEach(mapping::redrivenThrough);
            mappings.save(mapping);
        });
    }

    private static ResourceId parsed(String text, String field) {
        try {
            return ResourceId.parse(text);
        } catch (RuntimeException _) {
            throw new DeadLetterMappingException(MessagesProblems.UNKNOWN_TOPIC, field, "That is not a topic id.");
        }
    }

    /** The id must name a topic the cluster has. */
    private void requireLog(UUID clusterId, ResourceId id, String field) {
        if (!kinds.partitioned(clusterId, id.kind().value())) {
            throw new DeadLetterMappingException(
                    MessagesProblems.NOT_A_LOG, field, "That resource is not a topic: it is not a log.");
        }
        LogBounds bounds = extensions
                .forCluster(clusterId, LogBounds.class)
                .orElseThrow(() -> new DeadLetterMappingException(
                        MessagesProblems.NOT_A_LOG, field, "This cluster's system has no logs to map."));
        try {
            bounds.partitions(clusterId, id);
        } catch (NotFoundException _) {
            throw new DeadLetterMappingException(
                    MessagesProblems.UNKNOWN_TOPIC, field, "This cluster has no such topic.");
        }
    }

    private static DeadLetterMapping view(DeadLetterMappingEntity m) {
        return new DeadLetterMapping(
                m.getId(),
                m.getDeadLetter(),
                m.getOrigins(),
                watermarks(m.getRedrivenThrough()),
                m.getCreatedBy(),
                m.getCreatedAt());
    }

    /** The watermark map as the view lists it, ordered by partition. */
    public static List<DeadLetterWatermark> watermarks(Map<String, Long> through) {
        return through.entrySet().stream()
                .map(e -> new DeadLetterWatermark(Integer.parseInt(e.getKey()), e.getValue()))
                .sorted(Comparator.comparingInt(DeadLetterWatermark::partition))
                .toList();
    }
}
