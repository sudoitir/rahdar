package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeOutcome;
import io.github.sudoitir.rahdar.platform.clusters.LifecycleOutcome.NodeStatus;
import io.github.sudoitir.rahdar.platform.mcp.McpLifecycle;
import java.util.Arrays;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** When a change that ran on several nodes counts as uneven, the same for the API and for an agent. */
class LifecycleOutcomeTest {

    private static LifecycleOutcome of(boolean dryRun, NodeStatus... statuses) {
        return new LifecycleOutcome(
                dryRun,
                100,
                false,
                Arrays.stream(statuses)
                        .map(status -> new NodeOutcome(UUID.randomUUID(), "node", status, null, null))
                        .toList());
    }

    private static boolean shownAsPartial(LifecycleOutcome outcome) {
        boolean api = LifecycleViews.LifecycleOutcomeView.of(outcome).partial();
        boolean agent = McpLifecycle.summary("DELETE", "orders", true, outcome.dryRun(), new Attempt.Ok<>(outcome))
                .partial();
        assertThat(api).isEqualTo(agent);
        return api;
    }

    @ParameterizedTest
    @EnumSource(
            value = NodeStatus.class,
            names = {"IN_DOUBT", "FAILED", "SKIPPED_NOT_LIVE"})
    void oneNodeAppliedAndAnotherNotOrNotSurelyIsPartial(NodeStatus other) {
        assertThat(shownAsPartial(of(false, NodeStatus.APPLIED, other))).isTrue();
        assertThat(shownAsPartial(of(false, NodeStatus.ALREADY, other))).isTrue();
    }

    @Test
    void theSameEverywhereIsNotPartial() {
        assertThat(shownAsPartial(of(false, NodeStatus.APPLIED, NodeStatus.ALREADY)))
                .isFalse();
        assertThat(shownAsPartial(of(false, NodeStatus.IN_DOUBT, NodeStatus.IN_DOUBT)))
                .isFalse();
        assertThat(shownAsPartial(of(true, NodeStatus.WOULD_APPLY, NodeStatus.SKIPPED_NOT_LIVE)))
                .isFalse();
    }
}
