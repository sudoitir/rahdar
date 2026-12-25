package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.replica.HaProperties;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry.Replica;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Two fake replicas that tick by hand: only one that runs the plugin looks after its clusters. */
class PluginClusterOwnershipTest extends PostgresIntegrationTest {

    private static final HaProperties HA =
            new HaProperties(Duration.ofSeconds(5), Duration.ofSeconds(15), Duration.ZERO, Duration.ZERO);

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    PluginClusterStore store;

    private final String kind = "acme-" + UUID.randomUUID() + ":service";
    private final Set<UUID> serving = new HashSet<>();
    private final UUID one = UUID.randomUUID();
    private final UUID two = UUID.randomUUID();

    @BeforeEach
    void register() {
        for (int i = 0; i < 12; i++) {
            jdbc.update(
                    "INSERT INTO plugin_cluster (created_at, config_version, name, plugin_id, kind, kind_label, auth_type, config)"
                            + " VALUES (now() - interval '1 hour', 1, ?, 'acme', ?, 'Service', 'none', '{}')",
                    "svc-" + UUID.randomUUID(),
                    kind);
        }
    }

    @AfterEach
    void clean() {
        jdbc.update("DELETE FROM plugin_cluster WHERE kind = ?", kind);
    }

    private PluginClusterOwnership replica(UUID id) {
        ReplicaRegistry registry = mock();
        when(registry.id()).thenReturn(id);
        when(registry.state()).thenReturn(ReplicaRegistry.State.READY);
        when(registry.live()).thenReturn(List.of(ready(one), ready(two)));
        when(registry.having(anyString())).thenAnswer(_ -> Set.copyOf(serving));
        ServedKinds kinds = mock();
        when(kinds.current(anyString()))
                .thenAnswer(_ -> serving.contains(id) ? Optional.of(mock(ServedKinds.Served.class)) : Optional.empty());
        return new PluginClusterOwnership(jdbc, transactions, registry, mock(RahdarBus.class), HA, store, kinds);
    }

    private static Replica ready(UUID id) {
        return new Replica(id, "test", "test", ReplicaRegistry.State.READY, Instant.now(), Instant.now());
    }

    @Test
    void aReplicaWithoutThePluginTakesNoneHoweverLongTheyWait() {
        PluginClusterOwnership without = replica(one);
        PluginClusterOwnership with = replica(two);
        serving.add(two);

        without.tick();
        with.tick();

        assertThat(without.owned()).isEmpty();
        assertThat(with.owned()).hasSize(12);
    }

    @Test
    void givingOneUpDoesNotWaitForWhoeverDeletesIt() {
        PluginClusterOwnership first = replica(one);
        serving.add(one);
        first.tick();
        serving.clear();

        new TransactionTemplate(transactions).executeWithoutResult(_ -> {
            jdbc.queryForList("SELECT id FROM plugin_cluster WHERE kind = ? FOR UPDATE", kind);
            assertThat(CompletableFuture.runAsync(first::tick)).succeedsWithin(Duration.ofSeconds(5));
        });
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM plugin_cluster_lease l JOIN plugin_cluster c ON c.id = l.cluster_id"
                                + " WHERE c.kind = ? AND l.expires_at > now()",
                        Integer.class,
                        kind))
                .isZero();
    }

    @Test
    void theyAreGivenUpWhenThePluginStopsAndTakenWhereItRuns() {
        PluginClusterOwnership first = replica(one);
        PluginClusterOwnership second = replica(two);
        serving.add(one);
        first.tick();
        assertThat(first.owned()).hasSize(12);

        serving.clear();
        serving.add(two);
        first.tick();
        assertThat(first.owned()).isEmpty();
        second.tick();
        assertThat(second.owned()).hasSize(12);
    }
}
