package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingRepository;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMapping;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMappingRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterSuggestion;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterWatermark;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * An operator's mapping of a dead-letter topic to the topics it collects for, and the re-drive watermark kept with it
 * (ADR-0242). A mapping is a statement, audited as {@code DEAD_LETTER_MAP}; removing it never touches a topic. Name
 * patterns are offered as suggestions and are never read as mappings until an operator confirms one.
 */
@Service
@RequiredArgsConstructor
public class DeadLetterMappings {

    static final String MAP = "DEAD_LETTER_MAP";
    static final String UNMAP = "DEAD_LETTER_UNMAP";

    /** The name patterns that suggest a dead-letter topic, each with how its origin is named. */
    private static final Map<String, Pattern> PATTERNS = Map.of(
            "*.dlt", Pattern.compile("^(.+)\\.dlt$", Pattern.CASE_INSENSITIVE),
            "*-dlq", Pattern.compile("^(.+)-dlq$", Pattern.CASE_INSENSITIVE),
            "dlq.*", Pattern.compile("^dlq\\.(.+)$", Pattern.CASE_INSENSITIVE));

    private static final int SEARCH = 500;

    private final DeadLetterMappingRepository mappings;
    private final ClusterAccessGuard access;
    private final ActorResolver actors;
    private final AuditService audit;
    private final ClusterKinds kinds;
    private final SystemExtensions extensions;
    private final DestinationNames names;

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

    /** Topics whose names look like dead-letter topics of another topic that exists. Never a mapping. */
    @Transactional(readOnly = true)
    public List<DeadLetterSuggestion> suggestions(UUID clusterId) {
        access.requireVisible(clusterId);
        Set<String> mapped = new HashSet<>();
        mappings.findByClusterIdOrderByDeadLetterAsc(clusterId).forEach(m -> mapped.add(m.getDeadLetter()));
        Map<String, DeadLetterSuggestion> found = new LinkedHashMap<>();
        for (String needle : List.of("dlt", "dlq")) {
            for (DestinationNames.Name candidate : names.matching(Set.of(clusterId), needle, SEARCH)) {
                suggest(clusterId, candidate, mapped).ifPresent(s -> found.putIfAbsent(s.deadLetter(), s));
            }
        }
        return List.copyOf(found.values());
    }

    private Optional<DeadLetterSuggestion> suggest(
            UUID clusterId, DestinationNames.Name candidate, Set<String> mapped) {
        ResourceId deadLetter = new ResourceId(KindId.of(candidate.kind()), ResourcePath.of(candidate.name()));
        if (mapped.contains(deadLetter.format())) {
            return Optional.empty();
        }
        for (Map.Entry<String, Pattern> pattern : PATTERNS.entrySet()) {
            Matcher m = pattern.getValue().matcher(candidate.name());
            if (m.matches()) {
                String origin = m.group(1);
                boolean exists = names.matching(Set.of(clusterId), origin, SEARCH).stream()
                        .anyMatch(n -> n.name().equals(origin) && n.kind().equals(candidate.kind()));
                if (exists) {
                    ResourceId originId = new ResourceId(KindId.of(candidate.kind()), ResourcePath.of(origin));
                    return Optional.of(new DeadLetterSuggestion(
                            deadLetter.format(), List.of(originId.format()), pattern.getKey()));
                }
            }
        }
        return Optional.empty();
    }

    /** Maps the dead-letter topic to its origin topics, replacing the earlier mapping of the same topic. */
    @Transactional
    public DeadLetterMapping put(UUID clusterId, DeadLetterMappingRequest request) {
        ResourceId deadLetter = topic(clusterId, request.deadLetter(), "deadLetter");
        access.requireResource(
                clusterId, ResourceRef.destination(deadLetter.name()), MessagePermissions.DEAD_LETTER_MANAGE);
        List<String> origins = new ArrayList<>();
        for (int i = 0; i < request.origins().size(); i++) {
            ResourceId origin = topic(clusterId, request.origins().get(i), "origins[" + i + "]");
            if (!origins.contains(origin.format())) {
                origins.add(origin.format());
            }
        }
        AuditEvent event = audit.begin(
                actors.resolve(),
                MAP,
                "DESTINATION",
                deadLetter.name(),
                clusterId,
                null,
                Map.of("deadLetter", deadLetter.format(), "origins", origins),
                false);
        try {
            DeadLetterMappingEntity entity = mappings.findByClusterIdAndDeadLetter(clusterId, deadLetter.format())
                    .orElseGet(() -> new DeadLetterMappingEntity(
                            clusterId,
                            deadLetter.format(),
                            origins,
                            actors.resolve().displayName()));
            entity.origins(origins);
            DeadLetterMapping saved = view(mappings.save(entity));
            audit.succeed(event, origins.size());
            return saved;
        } catch (RuntimeException e) {
            audit.fail(event, e.getClass().getSimpleName());
            throw e;
        }
    }

    /** Removes the mapping. The topic and its records are not touched. */
    @Transactional
    public void delete(UUID clusterId, UUID mappingId) {
        DeadLetterMappingEntity mapping = mappings.findById(mappingId)
                .filter(m -> m.getClusterId().equals(clusterId))
                .orElseThrow(() -> new NotFoundException("dead-letter mapping", mappingId));
        ResourceId deadLetter = ResourceId.parse(mapping.getDeadLetter());
        access.requireResource(
                clusterId, ResourceRef.destination(deadLetter.name()), MessagePermissions.DEAD_LETTER_MANAGE);
        AuditEvent event = audit.begin(
                actors.resolve(),
                UNMAP,
                "DESTINATION",
                deadLetter.name(),
                clusterId,
                null,
                Map.of("deadLetter", mapping.getDeadLetter()),
                false);
        mappings.delete(mapping);
        audit.succeed(event, 1);
    }

    /** Raises the re-drive watermark of the dead-letter topic's mapping; no mapping, no watermark to keep. */
    @Transactional
    public void redriven(UUID clusterId, String deadLetter, Map<Integer, Long> throughOffsets) {
        mappings.findByClusterIdAndDeadLetter(clusterId, deadLetter).ifPresent(mapping -> {
            throughOffsets.forEach(mapping::redrivenThrough);
            mappings.save(mapping);
        });
    }

    private ResourceId topic(UUID clusterId, String text, String field) {
        ResourceId id;
        try {
            id = ResourceId.parse(text);
        } catch (RuntimeException _) {
            throw new DeadLetterMappingException(MessagesProblems.UNKNOWN_TOPIC, field, "That is not a topic id.");
        }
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
        return id;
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
