package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Requirement;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Facts;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.NodeFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.State;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FeatureLedgerTest {

    private static final Remedy SNIPPET = new Remedy(RemedyKind.CONFIGURATION, "Set it.", "a=b", "text/plain", null);

    private static Facts kafka(Map<String, CapabilityFact> capabilities, List<NodeFact> nodes) {
        return new Facts(
                "kafka",
                "Kafka",
                true,
                Set.of("DESTINATION", "SUBSCRIPTION"),
                Set.of("create", "delete"),
                Set.of(),
                capabilities,
                nodes);
    }

    private static Facts artemis(Map<String, CapabilityFact> capabilities, List<NodeFact> nodes) {
        return new Facts(
                "artemis",
                "Artemis",
                true,
                Set.of("DESTINATION", "CONNECTION"),
                Set.of("purge", "close"),
                Set.of("dead-letters"),
                capabilities,
                nodes);
    }

    private static NodeFact node(String name, String version, boolean active) {
        return new NodeFact(UUID.nameUUIDFromBytes(name.getBytes()), name, version, active);
    }

    private static Entry one(ClusterFeatureDef def, Facts facts) {
        return FeatureLedger.evaluate(List.of(def), facts).getFirst();
    }

    private static CapabilityFact available() {
        return new CapabilityFact(State.AVAILABLE, "ok", null);
    }

    @Test
    void aFeatureOfAnotherSystemIsNotApplicable() {
        Entry e = one(
                ClusterFeatureDef.read("routing", "Routes", "configure", new Requirement.OnSystem("artemis")),
                kafka(Map.of(), List.of()));
        assertThat(e.state()).isEqualTo(State.NOT_APPLICABLE);
        assertThat(e.reason()).contains("artemis").contains("Kafka");
        assertThat(e.visible()).isFalse();
    }

    @Test
    void aMissingCapabilityIsUnavailableWithItsRemedy() {
        Facts facts = kafka(
                Map.of("kafka.schema-registry", new CapabilityFact(State.UNAVAILABLE, "No registry.", SNIPPET)),
                List.of());
        Entry e = one(
                ClusterFeatureDef.read(
                        "kafka.schemas", "Schemas", "data", new Requirement.HasCapability("kafka.schema-registry")),
                facts);
        assertThat(e.state()).isEqualTo(State.UNAVAILABLE);
        assertThat(e.reason()).isEqualTo("No registry.");
        assertThat(e.remedy()).isEqualTo(SNIPPET);
        assertThat(e.visible()).isFalse();
    }

    @Test
    void aCapabilityNotAssessedIsUnknownAndStaysVisible() {
        Entry e = one(
                ClusterFeatureDef.read(
                        "kafka.schemas", "Schemas", "data", new Requirement.HasCapability("kafka.schema-registry")),
                kafka(Map.of(), List.of()));
        assertThat(e.state()).isEqualTo(State.UNKNOWN);
        assertThat(e.visible()).isTrue();
    }

    @Test
    void aWriteNeedsTheAccountToBeAllowedToChangeTheBroker() {
        Remedy rights = new Remedy(RemedyKind.CREDENTIALS, "Grant manage.", "<role/>", "application/xml", null);
        Facts refused = artemis(
                Map.of("management.write", new CapabilityFact(State.UNAVAILABLE, "Refused.", rights)), List.of());
        ClusterFeatureDef purge =
                ClusterFeatureDef.write("messages.purge", "Purge", "messages", new Requirement.HasKindVerb("purge"));
        assertThat(one(purge, refused).state()).isEqualTo(State.UNAVAILABLE);
        assertThat(one(purge, refused).remedy().kind()).isEqualTo(RemedyKind.CREDENTIALS);
        assertThat(one(purge, artemis(Map.of(), List.of())).state()).isEqualTo(State.UNKNOWN);
        assertThat(one(purge, artemis(Map.of("management.write", available()), List.of()))
                        .state())
                .isEqualTo(State.AVAILABLE);
    }

    @Test
    void theFirstUnmetRequirementInDeclarationOrderSpeaks() {
        Facts facts = kafka(
                Map.of(
                        "a", new CapabilityFact(State.UNAVAILABLE, "first", null),
                        "b", new CapabilityFact(State.UNAVAILABLE, "second", null)),
                List.of());
        Entry e = one(
                ClusterFeatureDef.read(
                        "x.y", "X", "g", new Requirement.HasCapability("a"), new Requirement.HasCapability("b")),
                facts);
        assertThat(e.reason()).isEqualTo("first");
    }

    @Test
    void notApplicableBeatsUnavailable() {
        Facts facts = kafka(Map.of("a", new CapabilityFact(State.UNAVAILABLE, "x", null)), List.of());
        Entry e = one(
                ClusterFeatureDef.read(
                        "x.y", "X", "g", new Requirement.HasCapability("a"), new Requirement.OnSystem("artemis")),
                facts);
        assertThat(e.state()).isEqualTo(State.NOT_APPLICABLE);
    }

    @Test
    void anyOfIsAvailableWhenOneIs() {
        Facts facts = new Facts(
                "rabbitmq",
                "RabbitMQ",
                true,
                Set.of(),
                Set.of(),
                Set.of(),
                Map.of(
                        "rabbitmq.shovels",
                        new CapabilityFact(State.UNAVAILABLE, "no shovel", SNIPPET),
                        "rabbitmq.federation",
                        available()),
                List.of());
        Requirement any = new Requirement.AnyOf(List.of(
                new Requirement.HasCapability("rabbitmq.shovels"),
                new Requirement.HasCapability("rabbitmq.federation")));
        assertThat(one(ClusterFeatureDef.read("rabbitmq.links", "Links", "g", any), facts)
                        .state())
                .isEqualTo(State.AVAILABLE);
    }

    @Test
    void resourceClassesAreUnknownNotUnavailableBeforeKindsAreRead() {
        Facts unread = new Facts("kafka", "Kafka", false, Set.of(), Set.of(), Set.of(), Map.of(), List.of());
        ClusterFeatureDef def = ClusterFeatureDef.read(
                "resources.connections", "Connections", "g", new Requirement.HasResourceClass("CONNECTION"));
        // Not read yet is not "cannot": the screen shows it, and a request for it passes.
        assertThat(one(def, unread).state()).isEqualTo(State.UNKNOWN);
        assertThat(one(def, kafka(Map.of(), List.of())).state()).isEqualTo(State.NOT_APPLICABLE);
        assertThat(one(def, artemis(Map.of(), List.of())).state()).isEqualTo(State.AVAILABLE);
    }

    @Test
    void aWriteWaitsForEveryNodeThatTakesCommands() {
        List<NodeFact> nodes = List.of(node("a", "2.40.0", true), node("b", "2.38.0", true));
        ClusterFeatureDef def =
                ClusterFeatureDef.write("x.y", "Do it", "g", new Requirement.MinVersion("artemis", "2.40.0"));
        Facts facts = artemis(Map.of("management.write", available()), nodes);
        Entry e = one(def, facts);
        assertThat(e.state()).isEqualTo(State.UNAVAILABLE);
        assertThat(e.reason()).contains("b (2.38.0)").doesNotContain("a (");
        assertThat(e.remedy().kind()).isEqualTo(RemedyKind.VERSION);
        assertThat(e.remedy().targetVersion()).isEqualTo("2.40.0");
        assertThat(e.nodes()).hasSize(2);
    }

    @Test
    void aWriteIgnoresAPassiveBackup() {
        List<NodeFact> nodes = List.of(node("live", "2.40.0", true), node("backup", "2.38.0", false));
        ClusterFeatureDef def =
                ClusterFeatureDef.write("x.y", "Do it", "g", new Requirement.MinVersion("artemis", "2.40.0"));
        assertThat(one(def, artemis(Map.of("management.write", available()), nodes))
                        .state())
                .isEqualTo(State.AVAILABLE);
    }

    @Test
    void aReadNeedsOneNodeAndNamesTheOthers() {
        List<NodeFact> nodes = List.of(node("a", "2.40.0", true), node("b", "2.38.0", true));
        ClusterFeatureDef def =
                ClusterFeatureDef.read("x.y", "See it", "g", new Requirement.MinVersion("artemis", "2.40.0"));
        Entry e = one(def, artemis(Map.of(), nodes));
        assertThat(e.state()).isEqualTo(State.AVAILABLE);
        assertThat(e.reason()).contains("b (2.38.0)");
        assertThat(e.nodes()).extracting("supported").containsExactly(true, false);
    }

    @Test
    void aReadNoNodeCanDoIsUnavailable() {
        List<NodeFact> nodes = List.of(node("a", "2.30.0", true));
        ClusterFeatureDef def =
                ClusterFeatureDef.read("x.y", "See it", "g", new Requirement.MinVersion("artemis", "2.40.0"));
        assertThat(one(def, artemis(Map.of(), nodes)).state()).isEqualTo(State.UNAVAILABLE);
    }

    @Test
    void aNodeWithoutAReleaseIsUnknownNeverUnsupported() {
        List<NodeFact> nodes = List.of(node("a", null, true), node("b", "garbage", true));
        ClusterFeatureDef def =
                ClusterFeatureDef.write("x.y", "Do it", "g", new Requirement.MinVersion("artemis", "2.40.0"));
        Entry e = one(def, artemis(Map.of("management.write", available()), nodes));
        assertThat(e.state()).isEqualTo(State.UNKNOWN);
        assertThat(e.visible()).isTrue();
    }

    @Test
    void anExtensionTheSystemDoesNotDeclareIsNotApplicable() {
        ClusterFeatureDef def = ClusterFeatureDef.read(
                "dead-letters", "Dead letters", "g", new Requirement.HasExtension("dead-letters"));
        assertThat(one(def, artemis(Map.of(), List.of())).state()).isEqualTo(State.AVAILABLE);
        assertThat(one(def, kafka(Map.of(), List.of())).state()).isEqualTo(State.NOT_APPLICABLE);
    }
}
