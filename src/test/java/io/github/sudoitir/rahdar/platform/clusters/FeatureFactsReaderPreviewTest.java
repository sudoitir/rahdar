package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.platform.broker.BrokerVersion;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Facts;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeReach;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeVersion;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The facts a check of an unregistered connection gives the feature ledger. */
class FeatureFactsReaderPreviewTest {

    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final FeatureFactsReader reader = new FeatureFactsReader(
            kinds,
            mock(SystemRegistration.class),
            mock(CapabilityAssessments.class),
            mock(TopologyDiscovery.class),
            mock(WriteEvidence.class));

    @Test
    void theFindingsAndNodesBecomeFactsAndTheKindsAreNotKnown() {
        when(kinds.systemNameOf("activemq")).thenReturn("ActiveMQ Classic");
        when(kinds.extensionsOfSystem("activemq")).thenReturn(Set.of("dead-letters"));
        List<AccessFinding> access = List.of(
                new AccessFinding("management.write", "UNAVAILABLE", "Read only.", null, null),
                new AccessFinding("messages.browse", "AVAILABLE", "", null, null));
        List<NodeReach> nodes = List.of(
                new NodeReach(
                        "a",
                        "h:61616",
                        List.of("BROKER"),
                        "OK",
                        null,
                        null,
                        new NodeVersion("6.1.0", BrokerVersion.support("6.1.0")),
                        null,
                        "ACTIVE"),
                new NodeReach("b", "h2:61616", List.of("BROKER"), "OK", null, null, null, null, "STANDBY"),
                new NodeReach("c", null, List.of(), "UNREACHABLE", "TIMEOUT", "down", null, null, null));

        Facts facts = reader.preview("activemq", access, nodes);

        assertThat(facts.systemId()).isEqualTo("activemq");
        assertThat(facts.systemName()).isEqualTo("ActiveMQ Classic");
        assertThat(facts.kindsKnown()).isFalse();
        assertThat(facts.extensions()).containsExactly("dead-letters");
        assertThat(facts.capabilities().get("management.write").state()).isEqualTo(FeatureState.UNAVAILABLE);
        assertThat(facts.capabilities().get("messages.browse").state()).isEqualTo(FeatureState.AVAILABLE);
        assertThat(facts.nodes())
                .extracting(n -> n.name(), n -> n.version(), n -> n.takesCommands())
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("a", "6.1.0", true),
                        org.assertj.core.groups.Tuple.tuple("b", null, false),
                        org.assertj.core.groups.Tuple.tuple("c", null, false));
    }
}
