package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.Resource;
import io.github.sudoitir.openbroker.model.ResourceQuery;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Notice;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Target;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What an ActiveMQ Classic browse returns of a queue. The broker hands a browse at most the queue's
 * {@code MaxBrowsePageSize} messages, so a search that reads a deeper queue live sees only the first window of it;
 * the plan says so, with the size the broker reports, and that capture reads all of it. The size is read from the
 * queues' listing at most once a minute per cluster; a broker that reports none is given the broker's default.
 */
@Component
@RequiredArgsConstructor
public class BrowseWindows {

    /** The broker's own default, used only when it does not report the queue's. */
    static final int DEFAULT_PAGE_SIZE = 400;

    private static final String ACTIVEMQ = "activemq";
    private static final KindId QUEUE = KindId.of("activemq.queue");
    private static final String PAGE_SIZE = "max_browse_page_size";
    private static final Duration TTL = Duration.ofMinutes(1);

    private final ClusterKinds kinds;
    private final BrokerGateway gateway;
    private final Clock clock;

    private final Map<UUID, Sizes> cache = new ConcurrentHashMap<>();

    private record Sizes(Instant read, Map<String, Integer> byQueue) {}

    /** A notice for each target whose queue holds more than one browse returns; none on any other system. */
    public List<Notice> notices(UUID clusterId, List<Target> targets) {
        List<Notice> out = new ArrayList<>();
        if (!ACTIVEMQ.equals(kinds.systemId(clusterId))
                || targets.stream().noneMatch(t -> t.messageCount() != null && t.messageCount() > 0)) {
            return out;
        }
        Map<String, Integer> sizes = sizes(clusterId);
        for (Target target : targets) {
            Integer reported = sizes.get(target.subscription());
            int window = reported != null ? reported : DEFAULT_PAGE_SIZE;
            if (target.messageCount() != null && target.messageCount() > window) {
                // A size the broker did not report is the default, and it is said to be one: stating it as the broker's
                // own figure contradicts the count of messages a browse actually returned.
                String limit = reported != null
                        ? "maxBrowsePageSize " + reported + ", " + reported + " returned"
                        : "the broker did not report its maxBrowsePageSize; it is " + DEFAULT_PAGE_SIZE
                                + " unless changed, so the browse may return a different number";
                out.add(new Notice(
                        Notice.Kind.BROWSE_WINDOW,
                        target.subscription(),
                        target.subscription() + " holds more than the broker returns to a browse (" + limit
                                + "). Turn on capture to search all of it."));
            }
        }
        return out;
    }

    private Map<String, Integer> sizes(UUID clusterId) {
        Instant now = clock.instant();
        Sizes held = cache.get(clusterId);
        if (held != null && held.read().plus(TTL).isAfter(now)) {
            return held.byQueue();
        }
        Map<String, Integer> read = read(clusterId);
        cache.put(clusterId, new Sizes(now, read));
        return read;
    }

    private Map<String, Integer> read(UUID clusterId) {
        Map<String, Integer> sizes = new HashMap<>();
        try {
            Optional<String> next = Optional.empty();
            do {
                ResourceQuery query = ResourceQuery.of(QUEUE).project(Set.of(PAGE_SIZE));
                var page = gateway.cluster(clusterId)
                        .resources()
                        .read(next.map(query::continueFrom).orElse(query))
                        .orThrow();
                for (Resource queue : page.items()) {
                    queue.attributes()
                            .raw(PAGE_SIZE)
                            .ifPresent(v -> sizes.put(queue.id().name(), number(v)));
                }
                next = page.continueToken();
            } while (next.isPresent());
        } catch (RuntimeException _) {
            // Unreadable now: the default stands, and the notice does not claim a size the broker never gave.
        }
        return Map.copyOf(sizes);
    }

    private static int number(Object value) {
        return value instanceof MetricValue metric ? (int) metric.asLong() : Integer.parseInt(String.valueOf(value));
    }
}
