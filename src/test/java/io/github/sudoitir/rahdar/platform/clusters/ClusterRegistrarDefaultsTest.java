package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.access.Capability;
import io.github.sudoitir.openbroker.access.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.ClusterRegistrar.DiscoveredNode;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** What a registrar says of an account's rights is the driver's own words, in capability order, with its remedy. */
class ClusterRegistrarDefaultsTest {

    private final ClusterRegistrar registrar = mock(ClusterRegistrar.class, CALLS_REAL_METHODS);

    @Test
    void theAccountsFindingsAreSortedByCapabilityWithTheDriversReasonAndRemedy() {
        Map<Capability, Assessment> assessed = Map.of(
                new Capability("messages.move"),
                Assessment.unavailable(
                        "The account may not invoke it.",
                        Optional.of(new Remedy("Grant the account the operation.", "<allow/>", "application/xml"))),
                new Capability("destinations.list"),
                Assessment.available("Listed."));

        List<AccessFinding> findings = registrar.access(assessed);

        assertThat(findings)
                .extracting(AccessFinding::capability)
                .containsExactly("destinations.list", "messages.move");
        AccessFinding listed = findings.get(0);
        assertThat(listed.status()).isEqualTo("AVAILABLE");
        assertThat(listed.snippet()).isNull();
        assertThat(listed.remedy()).isNull();
        assertThat(listed.applicable()).isTrue();
        AccessFinding move = findings.get(1);
        assertThat(move.status()).isEqualTo("UNAVAILABLE");
        assertThat(move.reason()).isEqualTo("The account may not invoke it.");
        assertThat(move.snippet()).isEqualTo("<allow/>");
        assertThat(move.remedy().text()).isEqualTo("Grant the account the operation.");
        assertThat(move.remedy().mediaType()).isEqualTo("application/xml");
    }

    @Test
    void aNodeWithNoPairIsNotPartOfAGroupThatSharesAStore() {
        DiscoveredNode node = new DiscoveredNode("id", "a", List.of());

        assertThat(node.serving()).isNull();
        assertThat(node.pair()).isNull();
    }

    @Test
    void theTwoServingCauseIsTheOneTheFailureAndTheProblemShare() {
        assertThat(ClusterRegistrar.TWO_SERVING).isEqualTo("two-serving");
    }
}
