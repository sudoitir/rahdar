package io.github.sudoitir.rahdar.feature.sets;

import io.github.sudoitir.rahdar.feature.sets.SetReader.Entry;
import io.github.sudoitir.rahdar.feature.sets.SetReader.Read;
import io.github.sudoitir.rahdar.feature.sets.SetReader.Section;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut;
import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Outcome;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Compares a set with what is there and says what applying it would do. Nothing is stored and nothing is changed. What
 * is kept here is planned first, whatever the clusters do. The clusters are read side by side, and one that does not answer leaves its entries unknown: what cannot be read is never
 * taken for missing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SetPlanner {

    private static final int SIDE_BY_SIDE = 8;
    private static final String UNREADABLE = "The cluster could not be read. Try again, or check its connection.";
    private static final String NOT_UNDERSTOOD =
            "The cluster answered with an error that is not known here. Try again, or look in the log for its type.";
    private static final String LATE = "The cluster did not answer in time. Try again.";
    private static final String NOT_ASKED =
            "The cluster was not asked: other clusters of the set took all the time. Try again, or split the set.";
    private static final String UNREADABLE_HERE = "What is there now could not be read. Try again.";

    private final SetReader reader;
    private final OperatorHandoff handoff;

    /**
     * How long a plan may take.
     *
     * @param all for every cluster together; one that got no turn by then is not asked
     * @param cluster for one cluster, so that one that hangs does not take the time of the others
     */
    public record Limits(Duration all, Duration cluster) {}

    /** Entries of one kind that are planned together. */
    private record Part<E extends Record>(SetKind<E> kind, UUID clusterId, List<Entry<E>> entries) {
        List<Planned> plan(Map<String, Set<String>> installed) {
            SetPlace place = new SetPlace(
                    clusterId,
                    (section, name) -> installed.getOrDefault(section, Set.of()).contains(name));
            List<Planned> planned =
                    kind.plan(place, entries.stream().map(Entry::declared).toList());
            if (planned.size() != entries.size()) {
                throw new IllegalStateException("The kind " + kind.section() + " planned " + planned.size() + " of "
                        + entries.size() + " entries");
            }
            return planned;
        }

        boolean asksCluster() {
            return kind.system().isPresent();
        }

        List<Planned> unknown(String reason) {
            return entries.stream().map(_ -> Planned.unknown(reason)).toList();
        }
    }

    /**
     * What applying the set would do now, as far as the caller may know.
     *
     * @param values the values document, or null
     * @throws SetInvalidException with every mistake in the documents
     */
    public SetPlan plan(String document, String values, Limits limits) {
        long started = System.nanoTime();
        Read set = reader.read(document, values);
        Map<String, UUID> clusterIds =
                set.clusters().stream().collect(Collectors.toMap(SetPlan.Cluster::alias, SetPlan.Cluster::id));
        List<Part<?>> parts = new ArrayList<>();
        set.sections().forEach(section -> parts(section, clusterIds).forEach(parts::add));
        Map<String, Set<String>> installed = new HashMap<>();
        set.sections().stream()
                .filter(section -> !section.kind().onCluster())
                .forEach(section -> installed.put(
                        section.kind().section(),
                        section.entries().stream().map(Entry::name).collect(Collectors.toSet())));

        // What Rahdar keeps comes first and apart, so that no cluster can take its time.
        Map<Part<?>, List<Planned>> answers = Collections.synchronizedMap(new IdentityHashMap<>());
        parts.stream().filter(part -> !part.asksCluster()).forEach(part -> answers.put(part, plan(part, installed)));
        List<List<Part<?>>> byCluster = List.copyOf(parts.stream()
                .filter(Part::asksCluster)
                .collect(Collectors.groupingBy(Part::clusterId, LinkedHashMap::new, Collectors.toList()))
                .values());
        Operator operator = handoff.capture();
        Duration left = limits.all().minusNanos(System.nanoTime() - started);
        List<Outcome<List<Part<?>>, Boolean>> outcomes = BoundedFanOut.run(
                byCluster,
                SIDE_BY_SIDE,
                left.isNegative() ? Duration.ZERO : left,
                new BoundedFanOut.Token(),
                (here, _) -> within(limits.cluster(), here, operator, installed, answers));

        Map<Entry<?>, Planned> planned = new IdentityHashMap<>();
        parts.stream().filter(part -> !part.asksCluster()).forEach(part -> put(planned, part, answers.get(part)));
        for (Outcome<List<Part<?>>, Boolean> outcome : outcomes) {
            for (Part<?> part : outcome.item()) {
                List<Planned> finished = answers.get(part);
                put(planned, part, finished != null ? finished : part.unknown(outcome.started() ? LATE : NOT_ASKED));
            }
        }
        List<SetPlan.Item> items = new ArrayList<>();
        for (Section<?> section : set.sections()) {
            for (Entry<?> entry : section.entries()) {
                items.add(new SetPlan.Item(
                        section.kind().section(), entry.cluster(), entry.name(), entry.line(), planned.get(entry)));
            }
        }
        return new SetPlan(set.name(), etag(document, values, clusterIds, items), set.clusters(), items);
    }

    private static void put(Map<Entry<?>, Planned> planned, Part<?> part, List<Planned> answers) {
        for (int e = 0; e < answers.size(); e++) {
            planned.put(part.entries().get(e), answers.get(e));
        }
    }

    private static <E extends Record> Stream<Part<E>> parts(Section<E> section, Map<String, UUID> clusterIds) {
        return section.entries().stream()
                .collect(Collectors.groupingBy(entry -> Optional.ofNullable(entry.cluster())))
                .entrySet()
                .stream()
                .flatMap(in -> batches(in.getValue(), section.kind().together())
                        .map(some -> new Part<>(
                                section.kind(), in.getKey().map(clusterIds::get).orElse(null), some)));
    }

    private static <T> Stream<List<T>> batches(List<T> all, int most) {
        return Stream.iterate(0, from -> from < all.size(), from -> from + Math.min(most, all.size()))
                .map(from -> all.subList(from, from + Math.min(most, all.size() - from)));
    }

    /** Asks one cluster until its time is over. What it answered by then is kept. */
    private Boolean within(
            Duration time,
            List<Part<?>> here,
            Operator operator,
            Map<String, Set<String>> installed,
            Map<Part<?>, List<Planned>> answers) {
        return BoundedFanOut.run(List.of(here), 1, time, new BoundedFanOut.Token(), (parts, token) -> {
                    handoff.callAs(operator, () -> {
                        ask(parts, installed, answers, token);
                        return null;
                    });
                    return true;
                })
                .getFirst()
                .done();
    }

    /** The parts on one cluster, one after the other. */
    private static void ask(
            List<Part<?>> parts,
            Map<String, Set<String>> installed,
            Map<Part<?>, List<Planned>> answers,
            BoundedFanOut.Token token) {
        String silent = null;
        for (Part<?> part : parts) {
            List<Planned> planned;
            if (silent == null) {
                try {
                    planned = part.plan(installed);
                } catch (BrokerConnectionException e) {
                    boolean answered = e.kind() == BrokerConnectionException.Kind.BAD_RESPONSE;
                    // What a cluster says in an answer that is not understood can name anything.
                    String reason = answered ? NOT_UNDERSTOOD : SecretRedactor.redact(e.getMessage());
                    if (answered) {
                        warn(part, e);
                    }
                    planned = part.unknown(reason);
                    // A cluster that refuses one thing still answers the next.
                    silent = answered || e.refusedOperation() ? null : reason;
                } catch (RuntimeException e) {
                    if (token.isCancelled()) {
                        return;
                    }
                    planned = failed(part, e);
                }
            } else {
                planned = part.unknown(silent);
            }
            if (token.isCancelled()) {
                return;
            }
            answers.put(part, planned);
        }
    }

    /** A part that asks no cluster. */
    private static List<Planned> plan(Part<?> part, Map<String, Set<String>> installed) {
        try {
            return part.plan(installed);
        } catch (RuntimeException e) {
            return failed(part, e);
        }
    }

    private static List<Planned> failed(Part<?> part, RuntimeException e) {
        warn(part, e);
        return part.unknown(part.asksCluster() ? UNREADABLE : UNREADABLE_HERE);
    }

    /** Without the messages, as a cluster's own text can hold a name or a secret. */
    private static void warn(Part<?> part, RuntimeException e) {
        String types = Stream.<Throwable>iterate(e, Objects::nonNull, Throwable::getCause)
                .limit(8)
                .map(cause -> cause.getClass().getSimpleName())
                .collect(Collectors.joining(", caused by "));
        StackTraceElement[] trace = e.getStackTrace();
        log.warn(
                "The {} of a set could not be planned on cluster {}: {} at {}",
                part.kind().section(),
                part.clusterId(),
                types,
                trace.length == 0 ? "an unknown place" : trace[0]);
    }

    /**
     * Names both documents, what was found and what would change. A missing permission and a note are left out, as
     * they can depend on who asks, and a reason, which only explains the state. Each part has its length in front, so that
     * no two plans read the same.
     */
    private static String etag(String document, String values, Map<String, UUID> clusterIds, List<SetPlan.Item> items) {
        List<String> parts = new ArrayList<>();
        parts.add(document);
        parts.add(values);
        for (SetPlan.Item item : items) {
            Planned planned = item.planned();
            parts.add(item.section());
            parts.add(
                    item.cluster() == null
                            ? null
                            : clusterIds.get(item.cluster()).toString());
            parts.add(item.name());
            parts.add(planned.state().name());
            parts.add(planned.observed());
            parts.add(String.valueOf(planned.operations()));
            planned.changes().forEach(change -> {
                parts.add(change.field());
                parts.add(change.before());
                parts.add(change.after());
            });
        }
        String all = parts.stream()
                .map(part -> part == null ? "-" : part.length() + ":" + part)
                .collect(Collectors.joining());
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(all.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
