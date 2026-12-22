package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.platform.broker.BrokerCapabilities.CapabilityAssessment;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessRemedy;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.KindView;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A write Rahdar made settles what the probe of a system that is read through a driver leaves unknown. */
class FeatureFactsReaderWriteEvidenceTest {

    private final UUID cluster = UUID.randomUUID();
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final SystemRegistration registration = mock(SystemRegistration.class);
    private final WriteEvidence evidence = mock(WriteEvidence.class);
    private final FeatureFactsReader reader = new FeatureFactsReader(
            kinds, registration, mock(CapabilityAssessments.class), mock(TopologyDiscovery.class), evidence);

    private void probed(String... unknown) {
        when(kinds.systemId(cluster)).thenReturn("activemq");
        when(kinds.kindsOf(cluster))
                .thenReturn(List.of(new KindView(
                        "activemq.queue", "SUBSCRIPTION", new KindName("queue", "queues"), false, List.of("delete"))));
        when(registration.handles("activemq")).thenReturn(true);
        List<AccessFinding> findings = Arrays.stream(unknown)
                .map(id -> new AccessFinding(id, "UNKNOWN", "The next write settles it.", null, null, true))
                .toList();
        when(registration.probeFindings(cluster)).thenReturn(Optional.of(findings));
    }

    @Test
    void aSuccessfulWriteSettlesTheWriteAndTheMessageActionsTheProbeLeftUnknown() {
        probed("management.write", "messages.move", "messages.copy", "messages.delete", "messages.browse");
        when(evidence.managementWrite(cluster))
                .thenReturn(Optional.of(CapabilityAssessment.available("A management write succeeded.")));

        var capabilities = reader.live(cluster).facts().capabilities();

        assertThat(capabilities.get("management.write").state()).isEqualTo(FeatureState.AVAILABLE);
        assertThat(capabilities.get("messages.move").state()).isEqualTo(FeatureState.AVAILABLE);
        assertThat(capabilities.get("messages.copy").state()).isEqualTo(FeatureState.AVAILABLE);
        assertThat(capabilities.get("messages.delete").state()).isEqualTo(FeatureState.AVAILABLE);
        // What a write does not settle stays as the probe left it.
        assertThat(capabilities.get("messages.browse").state()).isEqualTo(FeatureState.UNKNOWN);
    }

    @Test
    void aRefusalIsAFactOfItsFeatureWithWhatTheBrokerSaidAndTheGrantItsSystemNames() {
        when(kinds.systemId(cluster)).thenReturn("rabbitmq");
        when(registration.handles("rabbitmq")).thenReturn(true);
        when(registration.probeFindings(cluster))
                .thenReturn(Optional.of(List.of(new AccessFinding(
                        "management.write",
                        "UNKNOWN",
                        "The first call settles it.",
                        "rabbitmqctl set_permissions",
                        new AccessRemedy("Grant configure.", "rabbitmqctl set_permissions", "text/plain")))));
        when(evidence.managementWrite(cluster)).thenReturn(Optional.empty());
        when(evidence.refusals(cluster)).thenReturn(Map.of("subscriptions.manage", "access refused"));

        var refusals = reader.live(cluster).facts().refusals();

        assertThat(refusals).containsOnlyKeys("subscriptions.manage");
        CapabilityFact refusal = refusals.get("subscriptions.manage");
        assertThat(refusal.state()).isEqualTo(FeatureState.REFUSED);
        assertThat(refusal.reason()).isEqualTo("The broker refused this for the connection's account.");
        assertThat(refusal.remedy().text()).endsWith("The broker said: access refused");
        assertThat(refusal.remedy().kind()).isEqualTo(RemedyKind.CREDENTIALS);
        assertThat(refusal.remedy().snippet()).isEqualTo("rabbitmqctl set_permissions");
    }

    @Test
    void aGapOfTheAccountIsOneForItsCredentials() {
        AccessFinding quotas = new AccessFinding(
                "kafka.client-quotas", "UNAVAILABLE", "The account may not.", null, null, true, "account");
        AccessFinding stopped = new AccessFinding("management.write", "UNAVAILABLE", "Not reachable.", null, null);

        assertThat(FeatureFactsReader.fact(quotas).remedy().kind()).isEqualTo(RemedyKind.CREDENTIALS);
        assertThat(FeatureFactsReader.fact(quotas).remedy().text()).isNotBlank();
        assertThat(FeatureFactsReader.fact(stopped).remedy()).isNull();
    }

    @Test
    void withoutAWriteTheProbesUnknownStands() {
        probed("management.write");
        when(evidence.managementWrite(cluster)).thenReturn(Optional.empty());

        assertThat(reader.live(cluster)
                        .facts()
                        .capabilities()
                        .get("management.write")
                        .state())
                .isEqualTo(FeatureState.UNKNOWN);
    }
}
