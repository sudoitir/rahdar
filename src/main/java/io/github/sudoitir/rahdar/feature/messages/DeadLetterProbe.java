package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.model.PartitionId;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.Match;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterProbes.Row;
import io.github.sudoitir.rahdar.feature.messages.internal.persistence.DeadLetterMappingEntity;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterOrigins;
import io.github.sudoitir.rahdar.platform.broker.DeadLetterTopics;
import io.github.sudoitir.rahdar.platform.broker.LogBounds;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.LogPage;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The header check (ADR-0273): a bounded sample of the newest records of the topics a naming rule matched, to see
 * whether a record names the topic it came from. At most {@value #TOPICS_PER_RUN} topics per cluster per run, three
 * partitions of each and five records of each; a topic whose partitions did not move is not read again. Only origin
 * topic names that pass the topic-name check are kept: no body, key or other header is stored or logged, and a failure
 * is logged without the header's value.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DeadLetterProbe {

    static final int TOPICS_PER_RUN = 10;
    static final int PARTITIONS = 3;
    static final int RECORDS = 5;
    static final int MAX_ORIGINS = 5;

    private static final Duration RECHECK_UNCONFIRMED = Duration.ofMinutes(15);
    private static final Duration RECHECK_CONFIRMED = Duration.ofHours(24);
    private static final Pattern TOPIC_NAME = Pattern.compile("[A-Za-z0-9._-]{1,249}");

    private final ClusterDirectory clusters;
    private final SystemExtensions extensions;
    private final DestinationNames names;
    private final DeadLetterConventions conventions;
    private final DeadLetterMappings mappings;
    private final DeadLetterExclusions exclusions;
    private final DeadLetterProbes probes;
    private final BrokerMessages messages;
    private final Clock clock;

    /** One pass over every registered cluster; a cluster that fails leaves its rows as they were. */
    public void run() {
        for (RegisteredCluster cluster : clusters.clusters()) {
            try {
                probe(cluster.getId());
            } catch (RuntimeException e) {
                log.debug("The header check of cluster {} stopped: {}", cluster.getId(), e.toString());
            }
        }
    }

    /** One cluster's pass. */
    void probe(UUID clusterId) {
        Optional<DeadLetterOrigins> origins = extensions.forCluster(clusterId, DeadLetterOrigins.class);
        Optional<LogBounds> bounds = extensions.forCluster(clusterId, LogBounds.class);
        if (origins.isEmpty()
                || bounds.isEmpty()
                || extensions.forCluster(clusterId, DeadLetterTopics.class).isEmpty()
                || !names.status(clusterId).listed()) {
            return;
        }
        Set<String> skipped = new HashSet<>(exclusions.excluded(clusterId));
        mappings.entities(clusterId).stream()
                .map(DeadLetterMappingEntity::getDeadLetter)
                .forEach(skipped::add);
        List<Match> matched = conventions.matches(clusterId, names.ofCluster(clusterId)).stream()
                .filter(m -> !skipped.contains(m.topic()))
                .toList();
        Set<String> current = new HashSet<>();
        matched.forEach(m -> current.add(m.topic()));
        probes.retain(clusterId, current);

        Map<String, Row> known = probes.of(clusterId);
        Instant now = clock.instant();
        List<Match> due = matched.stream()
                .filter(m -> due(known.get(m.topic()), now))
                .sorted(Comparator.comparing((Match m) -> known.containsKey(m.topic()))
                        .thenComparing(m -> known.containsKey(m.topic())
                                ? known.get(m.topic()).probedAt()
                                : Instant.MIN))
                .limit(TOPICS_PER_RUN)
                .toList();
        for (Match match : due) {
            try {
                probeTopic(clusterId, match.topic(), known.get(match.topic()), bounds.get(), origins.get(), now);
            } catch (BrokerConnectionException e) {
                log.debug(
                        "Cluster {} is unreachable for the header check: {}",
                        clusterId,
                        e.getClass().getSimpleName());
                return;
            } catch (RuntimeException e) {
                log.debug(
                        "A topic of cluster {} could not be checked: {}",
                        clusterId,
                        e.getClass().getSimpleName());
            }
        }
    }

    private static boolean due(Row row, Instant now) {
        if (row == null) {
            return true;
        }
        Duration age = Duration.between(row.probedAt(), now);
        return age.compareTo(RECHECK_CONFIRMED) > 0 || (!row.confirmed() && age.compareTo(RECHECK_UNCONFIRMED) > 0);
    }

    private void probeTopic(
            UUID clusterId, String topic, Row before, LogBounds bounds, DeadLetterOrigins origins, Instant now) {
        ResourceId id = ResourceId.parse(topic);
        SortedMap<Integer, Bounds> partitions = bounds.partitions(clusterId, id);
        Map<String, Long> ends = new HashMap<>();
        partitions.forEach((partition, b) -> ends.put(String.valueOf(partition), b.end()));
        if (before != null && before.ends().equals(ends)) {
            probes.upsert(clusterId, topic, new Row(now, ends, before.origins(), before.confirmed()));
            return;
        }
        TreeSet<String> seen = new TreeSet<>();
        partitions.entrySet().stream()
                .filter(e -> e.getValue().end() > e.getValue().start())
                .sorted(Comparator.comparingLong(
                                (Map.Entry<Integer, Bounds> e) -> e.getValue().end())
                        .reversed())
                .limit(PARTITIONS)
                .forEach(e -> readOrigins(clusterId, id, e.getKey(), e.getValue(), origins, seen));
        TreeSet<String> merged = new TreeSet<>(before == null ? List.of() : before.origins());
        merged.addAll(seen);
        List<String> kept = new ArrayList<>(merged.stream().limit(MAX_ORIGINS).toList());
        boolean confirmed = !seen.isEmpty() || (before != null && before.confirmed());
        probes.upsert(clusterId, topic, new Row(now, ends, kept, confirmed));
    }

    private void readOrigins(
            UUID clusterId, ResourceId id, int partition, Bounds bounds, DeadLetterOrigins origins, Set<String> seen) {
        long from = Math.max(bounds.start(), bounds.end() - RECORDS);
        LogPage page = messages.browseLog(
                clusterId,
                id,
                partition,
                new Position.AtOffsets(Map.of(Shard.partition(PartitionId.of(String.valueOf(partition))), from)),
                RECORDS,
                null);
        for (LogPage.LogRecord record : page.records()) {
            Map<String, byte[]> headers = new HashMap<>();
            record.message()
                    .stringProperties()
                    .forEach((name, value) -> headers.put(name, value.getBytes(StandardCharsets.UTF_8)));
            origins.originTopic(headers)
                    .filter(name -> TOPIC_NAME.matcher(name).matches())
                    .ifPresent(seen::add);
        }
    }
}
