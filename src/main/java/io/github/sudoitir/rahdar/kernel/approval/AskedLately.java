package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.approval.OperationStore.Asked;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The changes people asked for in the last 30 days, for whoever counts them or tries a policy on them. */
@Component
@RequiredArgsConstructor
class AskedLately {

    static final int DAYS = 30;

    /** The most changes one answer looks at, the latest first. What is counted then starts at the oldest of them. */
    static final int LOOKED_AT = 5_000;

    private final OperationStore store;
    private final ScopeHierarchy scopes;
    private final OperationReaders readers;

    /**
     * @param changes newest first, without what only takes access away, which no policy may hold
     * @param since the start of the days looked at, or later when the records start later or there were more than are
     *     looked at
     * @param limited whether there were more than are looked at
     */
    record Lately(List<Asked> changes, Instant since, boolean limited) {}

    Lately read() {
        List<Asked> asked = store.asked(DAYS, LOOKED_AT);
        boolean limited = asked.size() == LOOKED_AT;
        Instant start = Instant.now().minus(Duration.ofDays(DAYS));
        Instant first = limited ? asked.getLast().at() : store.firstAsked().orElse(start);
        return new Lately(
                asked.stream()
                        .filter(change -> !EmergencyBrakes.TYPES.contains(change.type()))
                        .toList(),
                first.isAfter(start) ? first : start,
                limited);
    }

    /** Where it acted, as far as that was recorded. */
    List<OperationScope> places(Asked change) {
        return Stream.concat(
                        Stream.of(new OperationScope(change.clusterId(), change.environmentId())),
                        Stream.ofNullable(change.alsoClusterIds())
                                .flatMap(List::stream)
                                .map(id -> new OperationScope(id, scopes.environmentOf(id))))
                .toList();
    }

    /** Whether they may read a change; each cluster is looked up once, however many changes are asked about. */
    Predicate<Asked> readableBy(RahdarPrincipal me) {
        Map<UUID, Boolean> clusters = new HashMap<>();
        return change -> OperationReaders.owns(me, change.userId(), change.tokenId())
                || clusters.computeIfAbsent(change.clusterId(), cluster -> readers.mayRead(me, cluster));
    }
}
