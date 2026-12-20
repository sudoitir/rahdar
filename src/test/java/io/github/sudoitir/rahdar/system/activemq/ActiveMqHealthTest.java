package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth.Level;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import io.github.sudoitir.rahdar.system.activemq.ActiveMqHealth.Reading;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** A pair is healthy with one node serving; two serving or none serving is the cluster's worst state. */
class ActiveMqHealthTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000c1");

    @Test
    void oneServingNodeAndOneStandbyIsOk() {
        ClusterHealth health = ActiveMqHealth.judge(
                CLUSTER, List.of(Reading.serving("a"), Reading.standby("b")), SplitBrainStatus.NONE);

        assertThat(health.level()).isEqualTo(Level.OK);
        assertThat(health.liveEndpointNames()).containsExactly("a");
        assertThat(health.notes()).isEmpty();
    }

    @Test
    void twoServingNodesSeenOnTwoCyclesAreCritical() {
        ClusterHealth health = ActiveMqHealth.judge(
                CLUSTER, List.of(Reading.serving("a"), Reading.serving("b")), SplitBrainStatus.CRITICAL);

        assertThat(health.level()).isEqualTo(Level.CRITICAL);
        assertThat(health.splitBrain()).isEqualTo(SplitBrainStatus.CRITICAL);
        assertThat(health.liveEndpointNames()).containsExactly("a", "b");
        assertThat(health.notes().getFirst()).contains("Two nodes serve one shared store");
    }

    @Test
    void twoServingNodesSeenOnceAreBeingChecked() {
        ClusterHealth health = ActiveMqHealth.judge(
                CLUSTER, List.of(Reading.serving("a"), Reading.serving("b")), SplitBrainStatus.SUSPECTED);

        assertThat(health.level()).isEqualTo(Level.DEGRADED);
        assertThat(health.notes()).singleElement().asString().contains("Checking");
    }

    @Test
    void noServingNodeIsCriticalEvenWhenBothAnswer() {
        ClusterHealth health = ActiveMqHealth.judge(
                CLUSTER, List.of(Reading.standby("a"), Reading.standby("b")), SplitBrainStatus.NONE);

        assertThat(health.level()).isEqualTo(Level.CRITICAL);
        assertThat(health.liveEndpointNames()).isEmpty();
        assertThat(health.notes()).singleElement().asString().contains("No node serves");
    }

    @Test
    void aStandbyThatDoesNotAnswerDegradesAPairThatStillServes() {
        ClusterHealth health = ActiveMqHealth.judge(
                CLUSTER,
                List.of(Reading.serving("a"), Reading.silent("b", "Connection refused")),
                SplitBrainStatus.NONE);

        assertThat(health.level()).isEqualTo(Level.DEGRADED);
        assertThat(health.notes()).singleElement().asString().contains("Node b did not answer: Connection refused");
    }

    @Test
    void noNodeAnsweringIsCritical() {
        ClusterHealth health = ActiveMqHealth.judge(
                CLUSTER,
                List.of(Reading.silent("a", "timeout"), Reading.silent("b", "timeout")),
                SplitBrainStatus.NONE);

        assertThat(health.level()).isEqualTo(Level.CRITICAL);
        assertThat(health.notes()).anyMatch(note -> note.contains("No node answered"));
    }

    private static final Instant NOW = Instant.parse("2026-12-16T12:00:00Z");

    private final ActiveMqHealthStore store = Mockito.mock(ActiveMqHealthStore.class);
    private final ActiveMqHealth health = new ActiveMqHealth(store, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void aClusterTheScrapeHasNotReadIsUnknown() {
        Mockito.when(store.read(CLUSTER)).thenReturn(Optional.empty());

        ClusterHealth result = health.evaluate(CLUSTER, List.of(), Set.of());

        assertThat(health.system()).isEqualTo(ActiveMqModule.SYSTEM);
        assertThat(result.level()).isEqualTo(Level.UNKNOWN);
        assertThat(result.notes()).singleElement().asString().contains("has not read this cluster yet");
    }

    @Test
    void aVerdictOlderThanTheStaleWindowIsUnknownAndNamesWhenItWasRead() {
        Instant old = NOW.minus(ActiveMqHealth.STALE).minusSeconds(1);
        ClusterHealth ok =
                new ClusterHealth(CLUSTER, Level.OK, List.of("a"), SplitBrainStatus.NONE, false, List.of(), List.of());
        Mockito.when(store.read(CLUSTER)).thenReturn(Optional.of(new ActiveMqHealthStore.Stored(ok, old)));

        ClusterHealth result = health.evaluate(CLUSTER, List.of(), Set.of());

        assertThat(result.level()).isEqualTo(Level.UNKNOWN);
        assertThat(result.notes()).singleElement().asString().contains(old.toString());
    }

    @Test
    void aFreshVerdictIsReturnedAsTheScrapeStoredIt() {
        Instant recent = NOW.minus(ActiveMqHealth.STALE);
        ClusterHealth ok =
                new ClusterHealth(CLUSTER, Level.OK, List.of("a"), SplitBrainStatus.NONE, false, List.of(), List.of());
        Mockito.when(store.read(CLUSTER)).thenReturn(Optional.of(new ActiveMqHealthStore.Stored(ok, recent)));

        assertThat(health.evaluate(CLUSTER, List.of(), Set.of())).isEqualTo(ok);
    }

    @Test
    void aClusterNoNodeCouldBeReadForIsCriticalWithTheReason() {
        ClusterHealth result = ActiveMqHealth.unreachable(CLUSTER, "no endpoint answered");

        assertThat(result.level()).isEqualTo(Level.CRITICAL);
        assertThat(result.liveEndpointNames()).isEmpty();
        assertThat(result.splitBrain()).isEqualTo(SplitBrainStatus.NONE);
        assertThat(result.notes()).containsExactly("No node is reachable: no endpoint answered");
    }

    @Test
    void twoServingNodesWithNoSplitBrainVerdictYetAreBeingChecked() {
        ClusterHealth result = ActiveMqHealth.judge(
                CLUSTER, List.of(Reading.serving("a"), Reading.serving("b")), SplitBrainStatus.NONE);

        assertThat(result.level()).isEqualTo(Level.DEGRADED);
        assertThat(result.notes()).singleElement().asString().contains("Checking");
    }

    @Test
    void oneServingNodeInEachStoreOfANetworkIsOkAndNotASplit() {
        ClusterHealth health = ActiveMqHealth.judge(
                CLUSTER,
                List.of(
                        Reading.serving("a1").inStore("store@a"),
                        Reading.standby("a2").inStore("store@a"),
                        Reading.serving("b").inStore("node@b")),
                SplitBrainStatus.NONE);

        assertThat(health.level()).isEqualTo(Level.OK);
        assertThat(health.liveEndpointNames()).containsExactly("a1", "b");
        assertThat(health.notes()).isEmpty();
    }

    @Test
    void aStoreOfANetworkWithNoServingNodeDegradesTheClusterWhileAnotherStillServes() {
        ClusterHealth health = ActiveMqHealth.judge(
                CLUSTER,
                List.of(
                        Reading.serving("a").inStore("node@a"),
                        Reading.standby("b").inStore("node@b")),
                SplitBrainStatus.NONE);

        assertThat(health.level()).isEqualTo(Level.DEGRADED);
        assertThat(health.notes()).singleElement().asString().contains("No node of a message store serves");
    }
}
