package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.NodeOutcome;
import io.github.sudoitir.openbroker.Partial;
import io.github.sudoitir.rahdar.platform.broker.ClusterScrape.Subscriptions;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ClusterScrapeTest {

    private static boolean whole(NodeOutcome serving, NodeOutcome other) {
        return Subscriptions.whole(
                new Partial<>("page", Map.of(new NodeId("a"), serving, new NodeId("b"), other), Map.of()));
    }

    @Test
    void aStandbyThatIsNotAskedLeavesTheReadWhole() {
        assertThat(whole(NodeOutcome.APPLIED, NodeOutcome.SKIPPED)).isTrue();
    }

    @Test
    void aNodeThatFailedDoesNot() {
        assertThat(whole(NodeOutcome.APPLIED, NodeOutcome.FAILED)).isFalse();
        assertThat(whole(NodeOutcome.APPLIED, NodeOutcome.IN_DOUBT)).isFalse();
    }
}
