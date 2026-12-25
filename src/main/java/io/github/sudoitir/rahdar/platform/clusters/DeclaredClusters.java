package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.jobs.ScheduledJob;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFile.Entry;
import io.github.sudoitir.rahdar.platform.clusters.DeclaredClusterStore.Applied;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.stereotype.Component;

/**
 * Keeps the registered clusters as the file declares them. An entry that is new is registered, or takes over the one
 * cluster of its name and system, and an entry that changed replaces the cluster's connection. A cluster whose entry is
 * gone stays registered: its history and its grants would go with it.
 *
 * <p>Whoever can write the file already decides how the server runs, so the approval gate is not asked. Every change is
 * audited as the system's.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class DeclaredClusters {

    static final Duration INTERVAL = Duration.ofMinutes(1);
    private static final Duration LONGEST_WAIT = Duration.ofMinutes(30);

    private final ClusterFileProperties properties;
    private final ClusterFile file;
    private final DeclaredClusterStore store;
    private final ClusterService clusters;
    private final ClusterRepository repository;
    private final EnvironmentService environments;
    private final OperatorHandoff operators;
    private final Clock clock;

    /** Entries that failed: a wrong password that is tried every minute can lock the account. */
    private final Map<String, Failure> failures = new HashMap<>();

    private String fileProblem;

    private record Failure(String digest, String problem, Duration pause, Instant again) {}

    /** The job, registered beside the others. */
    @Configuration(proxyBeanMethods = false)
    static class Job {

        @Bean
        ScheduledJob declaredClustersJob(DeclaredClusters declared) {
            return ScheduledJob.fixedDelay(
                    "declared-clusters", "clusters", ScheduledJob.Scope.INSTALLATION, () -> INTERVAL, declared::apply);
        }
    }

    synchronized void apply() {
        if (!properties.given()) {
            // The console edits them again, so what was applied is no longer known when the setting comes back.
            store.releaseAllBut(Set.of());
            return;
        }
        List<Entry> entries;
        try {
            entries = file.read(Path.of(properties.file()));
            fileProblem = null;
        } catch (IllegalArgumentException e) {
            if (!e.getMessage().equals(fileProblem)) {
                log.error("The clusters file {} is not applied: {}", properties.file(), e.getMessage());
                fileProblem = e.getMessage();
            }
            return;
        }
        store.releaseAllBut(entries.stream().map(Entry::name).collect(Collectors.toSet()));
        failures.keySet().retainAll(entries.stream().map(Entry::name).toList());
        Map<String, Applied> applied = store.applied();
        for (Entry entry : entries) {
            Applied before = applied.get(entry.name());
            if (before == null || !entry.digest().equals(before.digest())) {
                attempt(entry, before);
            }
        }
    }

    private void attempt(Entry entry, Applied before) {
        Failure last = failures.get(entry.name());
        boolean same = last != null && last.digest().equals(entry.digest());
        if (same && clock.instant().isBefore(last.again())) {
            return;
        }
        String problem = entry.problem();
        if (problem == null) {
            try {
                operators.runAsSystem(() -> applyEntry(entry, before));
                failures.remove(entry.name());
                log.info("Applied the cluster {} from the clusters file", entry.name());
                return;
            } catch (RuntimeException e) {
                problem = e.getMessage() == null ? e.getClass().getSimpleName() : SecretRedactor.redact(e.getMessage());
            }
        }
        Duration wait = same ? last.pause().multipliedBy(2) : INTERVAL;
        if (wait.compareTo(LONGEST_WAIT) > 0) {
            wait = LONGEST_WAIT;
        }
        if (!same || !problem.equals(last.problem())) {
            log.warn("The cluster {} of the clusters file is not applied: {}", entry.name(), problem);
        }
        failures.put(
                entry.name(),
                new Failure(entry.digest(), problem, wait, clock.instant().plus(wait)));
    }

    private void applyEntry(Entry entry, Applied before) {
        RegisterClusterRequest given = entry.request();
        UUID environment = entry.environment() == null ? null : environments.named(entry.environment());
        RegisterClusterRequest request = new RegisterClusterRequest(
                given.system(), given.name(), given.description(), environment, false, given.connection());
        UUID clusterId = before != null ? before.clusterId() : registered(request);
        if (clusterId == null) {
            clusterId = clusters.registerDeclared(request);
        } else {
            clusters.replaceDeclared(clusterId, request);
        }
        store.put(clusterId, entry.name(), entry.environment(), entry.digest());
    }

    /** The one cluster of this name and system, or null. */
    private UUID registered(RegisterClusterRequest request) {
        List<ClusterEntity> named = repository.findByNameAndSystem(request.name(), request.system());
        if (named.size() > 1) {
            throw new IllegalArgumentException("More than one registered cluster has this name.");
        }
        return named.isEmpty() ? null : named.getFirst().getId();
    }
}
