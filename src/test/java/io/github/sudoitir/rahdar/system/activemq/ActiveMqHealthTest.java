package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth.Level;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import io.github.sudoitir.rahdar.system.activemq.ActiveMqHealth.Reading;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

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
}
