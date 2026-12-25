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
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Compares a set with what is there and says what applying it would do. Nothing is stored and nothing is changed. The
 * clusters are read side by side, and one that does not answer leaves its entries unknown: what cannot be read is never
 * taken for missing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SetPlanner {

    private static final int SIDE_BY_SIDE = 4;
    private static final String UNREADABLE = "The cluster could not be read. Try again, or check its connection.";
    private static final String LATE = "The cluster did not answer in time. Try again.";
    private static final String UNREADABLE_HERE = "What is there now could not be read. Try again.";

    private final SetReader reader;
    private final OperatorHandoff handoff;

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
    }

    /**
     * What applying the set would do now, as far as the caller may know.
     *
     * @param values the values document, or null
     * @param within how long it may take; a cluster that has not answered by then is unknown
     * @throws SetInvalidException with every mistake in the documents
     */
    public SetPlan plan(String document, String values, Duration within) {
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

        Map<Entry<?>, Planned> planned = new IdentityHashMap<>();
        List<List<Part<?>>> byCluster = List.copyOf(parts.stream()
                .collect(Collectors.groupingBy(part -> Optional.ofNullable(part.clusterId())))
                .values());
        Operator operator = handoff.capture();
        for (Outcome<List<Part<?>>, List<List<Planned>>> outcome : BoundedFanOut.run(
                byCluster,
                SIDE_BY_SIDE,
                within,
                new BoundedFanOut.Token(),
                (here, _) -> handoff.callAs(operator, () -> plan(here, installed)))) {
            for (int i = 0; i < outcome.item().size(); i++) {
                Part<?> part = outcome.item().get(i);
                List<Planned> answers = outcome.done()
                        ? outcome.value().get(i)
                        : unknown(part, outcome.failure() == null ? LATE : unreadable(part));
                for (int e = 0; e < answers.size(); e++) {
                    planned.put(part.entries().get(e), answers.get(e));
                }
            }
        }
        List<SetPlan.Item> items = new ArrayList<>();
        for (Section<?> section : set.sections()) {
            for (Entry<?> entry : section.entries()) {
                items.add(new SetPlan.Item(
                        section.kind().section(), entry.cluster(), entry.name(), entry.line(), planned.get(entry)));
            }
        }
        return new SetPlan(set.name(), etag(set, clusterIds, items), set.clusters(), items);
    }

    private static <E extends Record> Stream<Part<E>> parts(Section<E> section, Map<String, UUID> clusterIds) {
        return section.entries().stream()
                .collect(Collectors.groupingBy(entry -> Optional.ofNullable(entry.cluster())))
                .entrySet()
                .stream()
                .map(in -> new Part<>(
                        section.kind(), in.getKey().map(clusterIds::get).orElse(null), in.getValue()));
    }

    /** The parts on one cluster, one after the other. */
    private List<List<Planned>> plan(List<Part<?>> parts, Map<String, Set<String>> installed) {
        List<List<Planned>> planned = new ArrayList<>();
        String silent = null;
        for (Part<?> part : parts) {
            boolean asksCluster = part.kind().system().isPresent();
            if (silent != null && asksCluster) {
                planned.add(unknown(part, silent));
                continue;
            }
            try {
                planned.add(part.plan(installed));
            } catch (BrokerConnectionException e) {
                String reason = SecretRedactor.redact(e.getMessage());
                planned.add(unknown(part, reason));
                // A cluster that refuses one thing still answers the next.
                silent = asksCluster && !e.refusedOperation() ? reason : silent;
            } catch (RuntimeException e) {
                log.warn(
                        "The {} of a set could not be planned on cluster {}",
                        part.kind().section(),
                        part.clusterId(),
                        e);
                planned.add(unknown(part, unreadable(part)));
            }
        }
        return planned;
    }

    private static String unreadable(Part<?> part) {
        return part.kind().system().isPresent() ? UNREADABLE : UNREADABLE_HERE;
    }

    private static List<Planned> unknown(Part<?> part, String reason) {
        return part.entries().stream().map(_ -> Planned.unknown(reason)).toList();
    }

    /** Each part has its length in front, so that no two plans read the same. */
    private static String etag(Read set, Map<String, UUID> clusterIds, List<SetPlan.Item> items) {
        List<String> parts = new ArrayList<>();
        parts.add(set.name());
        for (SetPlan.Item item : items) {
            Planned planned = item.planned();
            parts.add(item.section());
            parts.add(
                    item.cluster() == null
                            ? null
                            : clusterIds.get(item.cluster()).toString());
            parts.add(item.name());
            parts.add(planned.state().name());
            parts.add(planned.detail());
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
