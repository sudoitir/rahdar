package io.github.sudoitir.rahdar.feature.messages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.DeadLetterRuleParams;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions.RuleChange;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterExclusions.DeadLetterExclusionParams;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings.DeadLetterMappingParams;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings.Seen;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What an approver reads of a change to a cluster's dead-letter list before releasing it. */
class DeadLetterGatedOperationsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String DLT = "kafka.topic/orders.dlt";

    private final ClusterEnvironmentIndex clusters = mock(ClusterEnvironmentIndex.class);
    private final DeadLetterGatedOperations beans = new DeadLetterGatedOperations();

    DeadLetterGatedOperationsTest() {
        when(clusters.labelOf(CLUSTER)).thenReturn("prod-eu");
    }

    @Test
    void aMappingShowsTheOriginsBeforeAndAfterAndRemovingItIsDestructive() {
        DeadLetterMappings mappings = mock(DeadLetterMappings.class);
        GatedOperation<DeadLetterMappingParams> operation = beans.deadLetterMappingOperation(mappings, clusters);
        Seen before = new Seen(UUID.randomUUID(), List.of("kafka.topic/orders"));
        DeadLetterMappingParams change =
                new DeadLetterMappingParams(CLUSTER, DLT, before, List.of("kafka.topic/payments"), true);
        DeadLetterMappingParams removal = new DeadLetterMappingParams(CLUSTER, DLT, before, null, false);
        when(mappings.stateNow(removal)).thenReturn("state");

        assertThat(operation.summary(change)).isEqualTo("Map dead-letter topic orders.dlt on prod-eu");
        assertThat(operation.display(change))
                .extracting(DisplayRow::label, DisplayRow::from, DisplayRow::to)
                .contains(tuple("Collects for", "orders", "payments"), tuple("Listed as dead letters", "no", "yes"));
        assertThat(operation.traits(change)).containsExactly(Trait.SETTINGS);
        assertThat(operation.traits(removal)).containsExactlyInAnyOrder(Trait.SETTINGS, Trait.DESTRUCTIVE);
        assertThat(operation.estimate(removal).detail()).contains("re-driven again");
        assertThat(operation.estimate(removal).etag()).isEqualTo("state");
        assertThat(operation.scope(change).clusterId()).isEqualTo(CLUSTER);
        operation.replay(change);
        verify(mappings).replay(change);
    }

    @Test
    void aHeldRemovalReadsBackAsARemoval() {
        DeadLetterMappingParams removal = new DeadLetterMappingParams(
                CLUSTER, DLT, new Seen(UUID.randomUUID(), List.of("kafka.topic/orders")), null, false);

        assertThat(JsonMapper.builder().build().readValue(CanonicalJson.write(removal), DeadLetterMappingParams.class))
                .isEqualTo(removal);
    }

    @Test
    void anExclusionAndARuleSayWhatIsListedAfterwards() {
        DeadLetterExclusions exclusions = mock(DeadLetterExclusions.class);
        GatedOperation<DeadLetterExclusionParams> exclusion = beans.deadLetterExclusionOperation(exclusions, clusters);
        DeadLetterExclusionParams exclude = new DeadLetterExclusionParams(CLUSTER, DLT, true);
        assertThat(exclusion.summary(exclude)).isEqualTo("Stop listing orders.dlt as a dead-letter topic on prod-eu");
        assertThat(exclusion.display(exclude)).contains(new DisplayRow("Listed as dead letters", "yes", "no"));
        exclusion.replay(exclude);
        verify(exclusions).replay(exclude);

        DeadLetterConventions conventions = mock(DeadLetterConventions.class);
        GatedOperation<DeadLetterRuleParams> rule = beans.deadLetterRuleOperation(conventions, clusters);
        DeadLetterRuleParams off =
                new DeadLetterRuleParams(CLUSTER, RuleChange.DISABLE, "builtin:origin.dlq", "{origin}.dlq");
        DeadLetterRuleParams gone = new DeadLetterRuleParams(CLUSTER, RuleChange.REMOVE, "r1", "{origin}.failed");
        assertThat(rule.summary(off)).isEqualTo("Turn off dead-letter naming rule {origin}.dlq on prod-eu");
        assertThat(rule.display(off)).contains(new DisplayRow("Rule", "on", "off"));
        assertThat(rule.traits(off)).containsExactly(Trait.SETTINGS);
        assertThat(rule.traits(gone)).contains(Trait.DESTRUCTIVE);
        rule.replay(gone);
        verify(conventions).replay(gone);
    }
}
