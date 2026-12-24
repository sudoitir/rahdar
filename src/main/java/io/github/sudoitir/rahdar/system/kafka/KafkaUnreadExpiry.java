package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.messaging.Position;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.operation.AttributeChange;
import io.github.sudoitir.openbroker.operation.Operation;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.LogBounds.Bounds;
import io.github.sudoitir.rahdar.platform.broker.UnreadExpiry;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The records that a topic deletes before a group reads them. Where the group would stand if it were moved to a time is
 * asked as a preview, which moves nothing and is answered for a running group too: what lies between is older than that.
 */
@Component
@RequiredArgsConstructor
class KafkaUnreadExpiry implements UnreadExpiry {

    private static final String CLEANUP = KafkaKinds.CONFIG_PREFIX + "cleanup.policy";
    private static final String RETENTION = KafkaKinds.CONFIG_PREFIX + "retention.ms";

    private static final Duration LONGEST_NOTICE = Duration.ofDays(1);

    private final BrokerGateway gateway;
    private final KafkaLogBounds bounds;

    @Override
    public String system() {
        return KafkaModule.SYSTEM;
    }

    @Override
    public Optional<Expiry> of(UUID clusterId, ResourceId subscription, Instant now) {
        ClusterConnection connection = gateway.cluster(clusterId);
        String topic = subscription.name();
        Optional<Settings> settings = settings(connection, topic);
        if (settings.isEmpty()) {
            return Optional.empty();
        }
        if (!settings.get().deletes()) {
            return Optional.of(new Expiry(0, 0, Duration.ZERO));
        }
        Optional<Duration> retention = settings.get().retention();
        Duration notice = retention.map(KafkaUnreadExpiry::notice).orElse(Duration.ZERO);
        // Without an age limit the topic may still have a size limit, so what was deleted is asked all the same.
        Position then = retention
                .<Position>map(kept -> new Position.AtTime(now.minus(kept).plus(notice)))
                .orElseGet(Position::earliest);
        Map<Integer, Bounds> log = bounds.partitions(clusterId, ResourceId.of(KafkaKinds.TOPIC.value(), topic));
        long lost = 0;
        long expiring = 0;
        for (AttributeChange change : KafkaFailures.call(
                        () -> connection.operations().preview(subscription, new Operation.Seek(then), Scope.whole()))
                .diff()) {
            if (!change.key().startsWith(KafkaKinds.OFFSETS + ".")
                    || change.before().isEmpty()) {
                continue;
            }
            Bounds partition = log.get(Integer.parseInt(change.key().substring(KafkaKinds.OFFSETS.length() + 1)));
            if (partition == null) {
                continue;
            }
            long at = number(change.before());
            lost += Math.max(0, partition.start() - at);
            if (retention.isPresent()) {
                expiring += Math.max(0, number(change.after()) - Math.max(at, partition.start()));
            }
        }
        return Optional.of(new Expiry(lost, expiring, notice));
    }

    /** A quarter of a short retention: with a day's notice, all that a topic kept for an hour holds would be expiring. */
    static Duration notice(Duration retention) {
        Duration quarter = retention.dividedBy(4);
        return quarter.compareTo(LONGEST_NOTICE) < 0 ? quarter : LONGEST_NOTICE;
    }

    /**
     * @param deletes whether it deletes records at all; one that is only compacted keeps the last of each key
     * @param retention for how long it keeps a record; empty when it has no limit of age
     */
    private record Settings(boolean deletes, Optional<Duration> retention) {}

    /** Empty where the topic's settings may not be read. */
    private static Optional<Settings> settings(ClusterConnection connection, String topic) {
        return KafkaGroups.read(
                        connection,
                        ResourceQuery.of(KafkaKinds.TOPIC)
                                .named(KafkaGroups.escape(topic))
                                .project(Set.of(CLEANUP, RETENTION)))
                .items()
                .stream()
                .filter(found -> found.id().name().equals(topic))
                .findFirst()
                .flatMap(found -> text(found, CLEANUP)
                        .flatMap(policy -> text(found, RETENTION)
                                .map(Long::parseLong)
                                .map(ms -> new Settings(
                                        policy.contains("delete"),
                                        ms < 0 ? Optional.empty() : Optional.of(Duration.ofMillis(ms))))));
    }

    private static Optional<String> text(Resource topic, String attribute) {
        return topic.attributes().raw(attribute).map(String::valueOf);
    }

    private static long number(Optional<?> offset) {
        return ((Number) offset.orElseThrow()).longValue();
    }
}
