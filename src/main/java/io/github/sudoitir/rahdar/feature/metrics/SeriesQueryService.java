package io.github.sudoitir.rahdar.feature.metrics;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.metrics.SeriesQuery.Split;
import io.github.sudoitir.rahdar.feature.metrics.web.MetricViews.MetricPoint;
import io.github.sudoitir.rahdar.feature.metrics.web.MetricViews.QueriedSeries;
import io.github.sudoitir.rahdar.feature.metrics.web.MetricViews.SeriesCluster;
import io.github.sudoitir.rahdar.feature.metrics.web.MetricViews.SeriesQueryResponse;
import io.github.sudoitir.rahdar.feature.metrics.web.MetricViews.SeriesSubscription;
import io.github.sudoitir.rahdar.kernel.core.HeavyTimeoutException;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceFilter;
import io.github.sudoitir.rahdar.platform.broker.KindInfo;
import io.github.sudoitir.rahdar.platform.broker.QueueRow;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds.SubjectName;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import io.github.sudoitir.rahdar.platform.scrape.MetricWindow;
import io.github.sudoitir.rahdar.platform.scrape.MetricWindow.Window;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshot;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.SeriesHistory;
import io.github.sudoitir.rahdar.platform.scrape.SubscriptionSeries;
import io.github.sudoitir.rahdar.platform.scrape.SubscriptionSeries.Reading;
import io.github.sudoitir.rahdar.platform.scrape.SubscriptionSeries.Subject;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Service;

/**
 * Answers a {@link SeriesQuery} for one caller. A cluster they may read whole is read from its totals; of any other,
 * only the subscriptions they may read are added up, and its series says so. A cluster that was named and is not there
 * for the caller is counted and never named, so a shared question cannot tell a reader which clusters exist.
 */
@Service
@RequiredArgsConstructor
public class SeriesQueryService {

    static final int MAX_TOP = 20;
    static final int MAX_NAME = 200;

    /** The most points an answer holds, over all its series and without the window before. */
    static final int MAX_POINTS = 4_000;

    private static final String WHAT = "metric queries";
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final Duration LONGEST_STEP = Duration.ofDays(3650);

    /**
     * A board asks a dozen of these at once. They queue here, so that they never hold more than a few of the database's
     * connections, and one user never more than half of those. Users share the turns of a slot by their id's hash.
     */
    private final Semaphore turns = new Semaphore(4, true);

    private final List<Semaphore> turnsOfUsers =
            Stream.generate(() -> new Semaphore(2, true)).limit(64).toList();

    private final ClusterDirectory directory;
    private final ClusterKinds kinds;
    private final PermissionResolver permissions;
    private final SeriesHistory history;
    private final SubscriptionSeries subscriptions;
    private final QueueSnapshots snapshots;
    private final ActorResolver actors;

    /** What is left of the time a request has, its wait included. */
    private static final class Deadline {

        private final long end = System.nanoTime() + TIMEOUT.toNanos();

        Duration left() {
            Duration left = Duration.ofNanos(end - System.nanoTime());
            if (left.isNegative()) {
                throw new HeavyTimeoutException(WHAT, TIMEOUT);
            }
            return left;
        }
    }

    /** The clusters that are read: by their totals, or by the subscriptions chosen in them. */
    private record Scope(Map<UUID, SeriesCluster> clusters, Set<UUID> whole, Set<Subject> chosen, Set<UUID> partial) {}

    private record Read(Subject subject, NavigableMap<Instant, Double> points) {

        double mean() {
            return points.values().stream()
                    .mapToDouble(Double::doubleValue)
                    .average()
                    .orElse(0);
        }
    }

    public SeriesQueryResponse query(SeriesQuery query) {
        requireValid(query);
        List<RegisteredCluster> visible = directory.clusters().stream()
                .filter(c -> permissions.canSeeCluster(c.getId()))
                .toList();
        Set<UUID> asked = new HashSet<>(query.clusters());
        List<RegisteredCluster> named = asked.isEmpty()
                ? visible
                : visible.stream().filter(c -> asked.contains(c.getId())).toList();
        Map<Boolean, List<RegisteredCluster>> reporting =
                named.stream().collect(Collectors.partitioningBy(c -> kinds.reports(c.getId(), query.metric())));

        int series = query.splitBy() == Split.TOTAL ? 1 : query.top();
        Window window = window(query, Math.min(MetricWindow.MAX_POINTS, MAX_POINTS / series));
        return inTurn(deadline -> {
            Scope scope = scope(query, reporting.get(true), deadline);
            Map<Subject, Double> weighed = query.splitBy() == Split.SUBSCRIPTION
                    ? subscriptions.weights(
                            reading(query, scope.chosen(), window.from(), query.to(), window.step(), deadline))
                    : Map.of();
            List<Read> all = query.splitBy() == Split.SUBSCRIPTION
                    ? bySubscription(query, scope, window, weighed, deadline)
                    : byCluster(query, scope, window.from(), query.to(), window.step(), deadline);
            List<Read> drawn = all.stream()
                    .sorted(Comparator.comparingDouble(Read::mean)
                            .reversed()
                            .thenComparing(r -> label(scope, r.subject()), String.CASE_INSENSITIVE_ORDER))
                    .limit(series)
                    .toList();
            int matched = Math.max(all.size(), weighed.size());
            Map<Subject, SeriesSubscription> said = named(drawn);
            Map<Subject, NavigableMap<Instant, Double>> before =
                    query.compare() ? before(query, scope, window, drawn, deadline) : Map.of();
            boolean gauge = MetricQueryService.isGauge(query.metric());
            return new SeriesQueryResponse(
                    query.metric(),
                    gauge ? "GAUGE" : "RATE",
                    gauge ? "count" : "msg/s",
                    query.splitBy(),
                    window.from(),
                    query.to(),
                    window.step().toString(),
                    window.truncated(),
                    drawn.stream()
                            .map(r -> view(query, scope, r, before.get(r.subject()), said.get(r.subject())))
                            .toList(),
                    Math.max(0, matched - drawn.size()),
                    refs(reporting.get(false)),
                    asked.isEmpty() ? 0 : asked.size() - named.size());
        });
    }

    /** With the window before, a step both can be read in: one that begins before the samples do has whole hours. */
    private Window window(SeriesQuery query, int points) {
        Window window = history.window(query.from(), query.to(), query.requestedStep(), points);
        if (!query.compare()) {
            return window;
        }
        Instant before = window.from().minus(Duration.between(window.from(), query.to()));
        Duration step =
                history.window(before, query.to(), window.step(), points).step();
        return new Window(window.from(), step, window.truncated() || !step.equals(window.step()));
    }

    private static void requireValid(SeriesQuery query) {
        if (!MetricQueryService.isKnown(query.metric())) {
            throw new IllegalArgumentException("unknown metric: " + query.metric());
        }
        if (!query.from().isBefore(query.to())) {
            throw new IllegalArgumentException("from must be before to");
        }
        if (query.top() < 1 || query.top() > MAX_TOP) {
            throw new IllegalArgumentException("top must be between 1 and " + MAX_TOP);
        }
        if (query.requestedStep() != null
                && (query.requestedStep().isNegative()
                        || query.requestedStep().isZero()
                        || query.requestedStep().compareTo(LONGEST_STEP) > 0)) {
            throw new IllegalArgumentException("step must be longer than nothing and at most ten years");
        }
        if (query.name() != null && query.name().length() > MAX_NAME) {
            throw new IllegalArgumentException("name must be at most " + MAX_NAME + " characters");
        }
    }

    private <T> T inTurn(Function<Deadline, T> read) {
        Deadline deadline = new Deadline();
        int slot = Math.floorMod(Objects.hashCode(actors.resolve().userId()), turnsOfUsers.size());
        return holding(turnsOfUsers.get(slot), deadline, () -> holding(turns, deadline, () -> read.apply(deadline)));
    }

    private static <T> T holding(Semaphore turns, Deadline deadline, Supplier<T> read) {
        try {
            if (!turns.tryAcquire(deadline.left().toNanos(), TimeUnit.NANOSECONDS)) {
                throw new HeavyTimeoutException(WHAT, TIMEOUT);
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            throw new HeavyTimeoutException(WHAT, TIMEOUT);
        }
        try {
            return read.get();
        } catch (QueryTimeoutException _) {
            throw new HeavyTimeoutException(WHAT, TIMEOUT);
        } finally {
            turns.release();
        }
    }

    private Scope scope(SeriesQuery query, List<RegisteredCluster> clusters, Deadline deadline) {
        Map<UUID, SeriesCluster> refs = new LinkedHashMap<>();
        Map<UUID, ResourceFilter> filters = new HashMap<>();
        Set<UUID> whole = new HashSet<>();
        Set<UUID> partial = new HashSet<>();
        Predicate<String> matches = matcher(query.name());
        for (RegisteredCluster c : clusters) {
            UUID id = c.getId();
            ResourceFilter filter = permissions.filter(id, ResourceType.SUBSCRIPTION);
            refs.put(id, ref(c));
            if (!filter.everything()) {
                partial.add(id);
            }
            if (filter.everything() && matches == null && query.splitBy() != Split.SUBSCRIPTION) {
                whole.add(id);
            } else {
                filters.put(id, filter);
            }
        }
        Map<UUID, List<KindInfo>> catalogues =
                filters.keySet().stream().collect(Collectors.toMap(Function.identity(), kinds::registered));
        Set<Subject> chosen = subscriptions.known(filters.keySet(), query.metric(), deadline.left()).stream()
                .filter(s -> chosen(s, catalogues.get(s.clusterId()), filters.get(s.clusterId()), matches))
                .collect(Collectors.toSet());
        return new Scope(refs, whole, chosen, partial);
    }

    /** Permissions are checked against the name that lists show, never against the path a sample is kept under. */
    private static boolean chosen(
            Subject subject, List<KindInfo> catalogue, ResourceFilter filter, Predicate<String> matches) {
        SubjectName said = ResourceIds.subjectName(catalogue, subject.name());
        // Without the cluster's kinds a slash may part a group from its topic, so nobody is let in by the whole text.
        boolean unsure = catalogue.isEmpty() && subject.name().indexOf('/') >= 0;
        return (unsure ? filter.everything() : filter.readable(said.name()))
                && (matches == null
                        || matches.test(said.name())
                        || said.within() != null && matches.test(said.within()));
    }

    /** The subscriptions that are drawn, as people name them, each with its id while the cluster still has it. */
    private Map<Subject, SeriesSubscription> named(List<Read> drawn) {
        Map<UUID, List<Subject>> byCluster = drawn.stream()
                .map(Read::subject)
                .filter(s -> s.name() != null)
                .collect(Collectors.groupingBy(Subject::clusterId));
        Map<Subject, SeriesSubscription> out = new HashMap<>();
        byCluster.forEach((clusterId, subjects) -> {
            List<KindInfo> catalogue = kinds.registered(clusterId);
            Map<String, QueueSnapshot> present = snapshots
                    .named(
                            directory.nodes(clusterId).stream()
                                    .map(ClusterNode::getId)
                                    .toList(),
                            subjects.stream().map(Subject::name).toList())
                    .stream()
                    .collect(Collectors.toMap(QueueSnapshot::queueName, Function.identity(), (a, _) -> a));
            for (Subject s : subjects) {
                SubjectName said = ResourceIds.subjectName(catalogue, s.name());
                out.put(s, new SeriesSubscription(said.name(), said.within(), idOf(present.get(s.name()), catalogue)));
            }
        });
        return out;
    }

    private static String idOf(QueueSnapshot row, List<KindInfo> catalogue) {
        if (row == null) {
            return null;
        }
        String kind = row.kind() == null || row.kind().isBlank()
                ? ResourceIds.firstKind(catalogue, ResourceClass.SUBSCRIPTION)
                        .map(KindId::value)
                        .orElse(null)
                : row.kind();
        if (kind == null) {
            return null;
        }
        String path = row.attributes().get(QueueRow.PATH);
        return path == null ? ResourceId.of(kind, row.queueName()).format() : kind + '/' + path;
    }

    /** Null for no name at all, which matches everything. */
    static Predicate<String> matcher(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String wanted = name.strip();
        if (wanted.indexOf('*') < 0) {
            String part = wanted.toLowerCase(Locale.ROOT);
            return n -> n.toLowerCase(Locale.ROOT).contains(part);
        }
        String[] parts = wanted.toLowerCase(Locale.ROOT).split("\\*+", -1);
        return n -> fits(n.toLowerCase(Locale.ROOT), parts);
    }

    /** Each part after the one before it, the first at the start and the last at the end: linear, unlike a regex. */
    private static boolean fits(String name, String[] parts) {
        String last = parts[parts.length - 1];
        int at = parts[0].length();
        if (!name.startsWith(parts[0])) {
            return false;
        }
        for (int i = 1; i < parts.length - 1; i++) {
            int found = name.indexOf(parts[i], at);
            if (found < 0) {
                return false;
            }
            at = found + parts[i].length();
        }
        return name.length() - last.length() >= at && name.endsWith(last);
    }

    private List<Read> bySubscription(
            SeriesQuery query, Scope scope, Window window, Map<Subject, Double> weights, Deadline deadline) {
        List<Subject> largest = scope.chosen().stream()
                .sorted(Comparator.comparingDouble((Subject s) -> weights.getOrDefault(s, -1.0))
                        .reversed()
                        .thenComparing(Subject::name)
                        .thenComparing(Subject::clusterId))
                .limit(query.top())
                .toList();
        return collect(
                subscriptions
                        .each(reading(query, largest, window.from(), query.to(), window.step(), deadline))
                        .stream());
    }

    /** Each cluster's series, or all of them as one. */
    private List<Read> byCluster(
            SeriesQuery query, Scope scope, Instant from, Instant to, Duration step, Deadline deadline) {
        Stream<SubscriptionSeries.SubjectBucket> totals = history
                .byCluster(
                        MetricQueryService.isGauge(query.metric()),
                        scope.whole(),
                        List.of(query.metric()),
                        from,
                        to,
                        step,
                        deadline.left())
                .stream()
                .map(b -> new SubscriptionSeries.SubjectBucket(new Subject(b.clusterId(), null), b.ts(), b.value()));
        Stream<SubscriptionSeries.SubjectBucket> parts =
                subscriptions.together(reading(query, scope.chosen(), from, to, step, deadline)).stream();
        Stream<SubscriptionSeries.SubjectBucket> buckets = Stream.concat(totals, parts);
        if (query.splitBy() == Split.TOTAL) {
            Subject all = new Subject(null, null);
            buckets = buckets.map(b -> new SubscriptionSeries.SubjectBucket(all, b.ts(), b.value()));
        }
        return collect(buckets);
    }

    private static List<Read> collect(Stream<SubscriptionSeries.SubjectBucket> buckets) {
        Map<Subject, NavigableMap<Instant, Double>> bySubject = new LinkedHashMap<>();
        buckets.forEach(b ->
                bySubject.computeIfAbsent(b.subject(), _ -> new TreeMap<>()).merge(b.ts(), b.value(), Double::sum));
        List<Read> out = new ArrayList<>();
        bySubject.forEach((subject, points) -> out.add(new Read(subject, points)));
        return out;
    }

    /** The window before, of the series that are drawn, moved onto this window's times. */
    private Map<Subject, NavigableMap<Instant, Double>> before(
            SeriesQuery query, Scope scope, Window window, List<Read> drawn, Deadline deadline) {
        long step = window.step().toSeconds();
        long range = Duration.between(window.from(), query.to()).toSeconds();
        // Whole buckets, so that both windows have theirs at the same places.
        Duration shift = Duration.ofSeconds(Math.ceilDiv(range, step) * step);
        Instant from = window.from().minus(shift);
        Instant to = query.to().minus(shift);
        List<Read> reads;
        if (query.splitBy() == Split.SUBSCRIPTION) {
            List<Subject> subjects = drawn.stream().map(Read::subject).toList();
            reads = collect(subscriptions.each(reading(query, subjects, from, to, window.step(), deadline)).stream());
        } else {
            reads = byCluster(query, scope, from, to, window.step(), deadline);
        }
        Map<Subject, NavigableMap<Instant, Double>> out = new HashMap<>();
        for (Read r : reads) {
            NavigableMap<Instant, Double> moved = new TreeMap<>();
            r.points().forEach((ts, value) -> moved.put(ts.plus(shift), value));
            out.put(r.subject(), moved);
        }
        return out;
    }

    private static Reading reading(
            SeriesQuery query,
            Collection<Subject> subjects,
            Instant from,
            Instant to,
            Duration step,
            Deadline deadline) {
        return new Reading(
                MetricQueryService.isGauge(query.metric()), query.metric(), subjects, from, to, step, deadline.left());
    }

    private static QueriedSeries view(
            SeriesQuery query,
            Scope scope,
            Read read,
            NavigableMap<Instant, Double> before,
            SeriesSubscription subscription) {
        Subject subject = read.subject();
        boolean partial =
                switch (query.splitBy()) {
                    case TOTAL -> !scope.partial().isEmpty();
                    case CLUSTER -> scope.partial().contains(subject.clusterId());
                    case SUBSCRIPTION -> false;
                };
        return new QueriedSeries(
                subject.clusterId() == null ? null : scope.clusters().get(subject.clusterId()),
                subscription,
                partial,
                points(read.points()),
                query.compare() ? points(before == null ? new TreeMap<>() : before) : null);
    }

    private static List<MetricPoint> points(NavigableMap<Instant, Double> points) {
        return points.entrySet().stream()
                .map(e -> new MetricPoint(e.getKey(), e.getValue(), null))
                .toList();
    }

    private static String label(Scope scope, Subject subject) {
        String cluster = subject.clusterId() == null
                ? ""
                : scope.clusters().get(subject.clusterId()).name();
        return subject.name() == null ? cluster : subject.name() + ' ' + cluster;
    }

    private List<SeriesCluster> refs(List<RegisteredCluster> clusters) {
        return clusters.stream().map(this::ref).toList();
    }

    private SeriesCluster ref(RegisteredCluster cluster) {
        return new SeriesCluster(cluster.getId(), cluster.getName(), kinds.systemName(cluster.getId()));
    }
}
