package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Requirement;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Facts;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.NodeFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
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
        return new CapabilityFact(FeatureState.AVAILABLE, "ok", null);
    }

    @Test
    void aFeatureOfAnotherSystemIsNotApplicable() {
        Entry e = one(
                ClusterFeatureDef.read("routing", "Routes", "configure", new Requirement.OnSystem("artemis")),
                kafka(Map.of(), List.of()));
        assertThat(e.state()).isEqualTo(FeatureState.NOT_APPLICABLE);
        assertThat(e.reason()).contains("artemis").contains("Kafka");
        assertThat(e.visible()).isFalse();
    }

    @Test
    void aMissingCapabilityIsUnavailableWithItsRemedy() {
        Facts facts = kafka(
                Map.of("kafka.schema-registry", new CapabilityFact(FeatureState.UNAVAILABLE, "No registry.", SNIPPET)),
                List.of());
        Entry e = one(
                ClusterFeatureDef.read(
                        "kafka.schemas", "Schemas", "data", new Requirement.HasCapability("kafka.schema-registry")),
                facts);
        assertThat(e.state()).isEqualTo(FeatureState.UNAVAILABLE);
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
        assertThat(e.state()).isEqualTo(FeatureState.UNKNOWN);
        assertThat(e.visible()).isTrue();
    }

    private static final Remedy GRANT = new Remedy(RemedyKind.CREDENTIALS, "Grant it.", null, null, null, "account");

    /** An Artemis cluster that has taken a write, and refused the account one through {@code feature}. */
    private static Facts refusing(String feature, Map<String, CapabilityFact> capabilities) {
        return new Facts(
                "artemis",
                "Artemis",
                true,
                Set.of("DESTINATION"),
                Set.of("purge"),
                Set.of(),
                capabilities,
                List.of(),
                id -> id,
                Map.of(feature, new CapabilityFact(FeatureState.REFUSED, "Refused.", GRANT)));
    }

    @Test
    void aRefusedWriteChangesItsOwnFeatureOnly() {
        Facts facts = refusing("routing.manage", Map.of("management.write", available()));
        ClusterFeatureDef diverts = ClusterFeatureDef.write("routing.manage", "Change diverts", "messaging");
        ClusterFeatureDef purge =
                ClusterFeatureDef.write("messages.purge", "Purge", "messaging", new Requirement.HasKindVerb("purge"));

        Entry refused = one(diverts, facts);

        assertThat(refused.state()).isEqualTo(FeatureState.REFUSED);
        assertThat(refused.remedy()).isEqualTo(GRANT);
        assertThat(one(purge, facts).state()).isEqualTo(FeatureState.AVAILABLE);
        // Before any write has succeeded, too: a refusal of one says nothing about the other.
        assertThat(one(purge, refusing("routing.manage", Map.of())).state()).isEqualTo(FeatureState.UNKNOWN);
        assertThat(one(diverts, refusing("routing.manage", Map.of())).state()).isEqualTo(FeatureState.REFUSED);
    }

    @Test
    void whatTheClusterCannotDoSpeaksBeforeARefusal() {
        Facts facts = refusing(
                "x.manage", Map.of("x", new CapabilityFact(FeatureState.UNAVAILABLE, "The plugin is off.", SNIPPET)));

        Entry e = one(ClusterFeatureDef.write("x.manage", "X", "messaging", new Requirement.HasCapability("x")), facts);

        assertThat(e.state()).isEqualTo(FeatureState.UNAVAILABLE);
        assertThat(e.reason()).isEqualTo("The plugin is off.");
    }

    /** A broker that does not answer has a remedy for the management channel too, and has refused nobody. */
    @Test
    void aGapWithoutAnAccountsRefusalIsUnavailableWhateverKindItsRemedyIs() {
        Remedy network =
                new Remedy(RemedyKind.CREDENTIALS, "Let the console listen.", "<Call/>", "application/xml", null);
        Facts stopped = artemis(
                Map.of("management.write", new CapabilityFact(FeatureState.UNAVAILABLE, "Not reachable.", network)),
                List.of());

        Entry e = one(
                ClusterFeatureDef.write("messages.purge", "Purge", "messaging", new Requirement.HasKindVerb("purge")),
                stopped);

        assertThat(e.state()).isEqualTo(FeatureState.UNAVAILABLE);
    }

    @Test
    void ofSeveralWaysTheOneAGrantOpensSpeaks() {
        ClusterFeatureDef either = ClusterFeatureDef.read(
                "x",
                "X",
                "messaging",
                ClusterFeatureDef.anyOf(ClusterFeatureDef.capability("a"), ClusterFeatureDef.capability("b")));
        CapabilityFact missing = new CapabilityFact(FeatureState.UNAVAILABLE, "Off.", SNIPPET);
        CapabilityFact refused = new CapabilityFact(FeatureState.UNAVAILABLE, "Refused.", GRANT);

        assertThat(one(either, artemis(Map.of("a", missing, "b", refused), List.of()))
                        .state())
                .isEqualTo(FeatureState.REFUSED);
        assertThat(one(either, artemis(Map.of("a", refused, "b", available()), List.of()))
                        .state())
                .isEqualTo(FeatureState.AVAILABLE);
    }

    @Test
    void aWriteNeedsTheAccountToBeAllowedToChangeTheBroker() {
        Remedy rights = new Remedy(
                RemedyKind.CREDENTIALS, "Grant manage.", "<role/>", "application/xml", null, FeatureLedger.ACCOUNT);
        Facts refused = artemis(
                Map.of("management.write", new CapabilityFact(FeatureState.UNAVAILABLE, "Refused.", rights)),
                List.of());
        ClusterFeatureDef purge =
                ClusterFeatureDef.write("messages.purge", "Purge", "messages", new Requirement.HasKindVerb("purge"));
        // The cluster can purge; its broker does not let this account. So it stays offered, with the reason.
        assertThat(one(purge, refused).state()).isEqualTo(FeatureState.REFUSED);
        assertThat(one(purge, refused).visible()).isTrue();
        assertThat(one(purge, refused).reason()).isEqualTo("Refused.");
        assertThat(one(purge, refused).remedy().kind()).isEqualTo(RemedyKind.CREDENTIALS);
        assertThat(one(purge, artemis(Map.of(), List.of())).state()).isEqualTo(FeatureState.UNKNOWN);
        assertThat(one(purge, artemis(Map.of("management.write", available()), List.of()))
                        .state())
                .isEqualTo(FeatureState.AVAILABLE);
    }

    @Test
    void theFirstUnmetRequirementInDeclarationOrderSpeaks() {
        Facts facts = kafka(
                Map.of(
                        "a", new CapabilityFact(FeatureState.UNAVAILABLE, "first", null),
                        "b", new CapabilityFact(FeatureState.UNAVAILABLE, "second", null)),
                List.of());
        Entry e = one(
                ClusterFeatureDef.read(
                        "x.y", "X", "g", new Requirement.HasCapability("a"), new Requirement.HasCapability("b")),
                facts);
        assertThat(e.reason()).isEqualTo("first");
    }

    @Test
    void notApplicableBeatsUnavailable() {
        Facts facts = kafka(Map.of("a", new CapabilityFact(FeatureState.UNAVAILABLE, "x", null)), List.of());
        Entry e = one(
                ClusterFeatureDef.read(
                        "x.y", "X", "g", new Requirement.HasCapability("a"), new Requirement.OnSystem("artemis")),
                facts);
        assertThat(e.state()).isEqualTo(FeatureState.NOT_APPLICABLE);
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
                        new CapabilityFact(FeatureState.UNAVAILABLE, "no shovel", SNIPPET),
                        "rabbitmq.federation",
                        available()),
                List.of());
        Requirement any = new Requirement.AnyOf(List.of(
                new Requirement.HasCapability("rabbitmq.shovels"),
                new Requirement.HasCapability("rabbitmq.federation")));
        assertThat(one(ClusterFeatureDef.read("rabbitmq.links", "Links", "g", any), facts)
                        .state())
                .isEqualTo(FeatureState.AVAILABLE);
    }

    @Test
    void resourceClassesAreUnknownNotUnavailableBeforeKindsAreRead() {
        Facts unread = new Facts("kafka", "Kafka", false, Set.of(), Set.of(), Set.of(), Map.of(), List.of());
        ClusterFeatureDef def = ClusterFeatureDef.read(
                "resources.connections", "Connections", "g", new Requirement.HasResourceClass("CONNECTION"));
        // Not read yet is not "cannot": the screen shows it, and a request for it passes.
        assertThat(one(def, unread).state()).isEqualTo(FeatureState.UNKNOWN);
        assertThat(one(def, kafka(Map.of(), List.of())).state()).isEqualTo(FeatureState.NOT_APPLICABLE);
        assertThat(one(def, artemis(Map.of(), List.of())).state()).isEqualTo(FeatureState.AVAILABLE);
    }

    @Test
    void aWriteWaitsForEveryNodeThatTakesCommands() {
        List<NodeFact> nodes = List.of(node("a", "2.40.0", true), node("b", "2.38.0", true));
        ClusterFeatureDef def =
                ClusterFeatureDef.write("x.y", "Do it", "g", new Requirement.MinVersion("artemis", "2.40.0"));
        Facts facts = artemis(Map.of("management.write", available()), nodes);
        Entry e = one(def, facts);
        assertThat(e.state()).isEqualTo(FeatureState.UNAVAILABLE);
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
                .isEqualTo(FeatureState.AVAILABLE);
    }

    @Test
    void aReadNeedsOneNodeAndNamesTheOthers() {
        List<NodeFact> nodes = List.of(node("a", "2.40.0", true), node("b", "2.38.0", true));
        ClusterFeatureDef def =
                ClusterFeatureDef.read("x.y", "See it", "g", new Requirement.MinVersion("artemis", "2.40.0"));
        Entry e = one(def, artemis(Map.of(), nodes));
        assertThat(e.state()).isEqualTo(FeatureState.AVAILABLE);
        assertThat(e.reason()).contains("b (2.38.0)");
        assertThat(e.nodes()).extracting("supported").containsExactly(true, false);
    }

    @Test
    void aReadNoNodeCanDoIsUnavailable() {
        List<NodeFact> nodes = List.of(node("a", "2.30.0", true));
        ClusterFeatureDef def =
                ClusterFeatureDef.read("x.y", "See it", "g", new Requirement.MinVersion("artemis", "2.40.0"));
        assertThat(one(def, artemis(Map.of(), nodes)).state()).isEqualTo(FeatureState.UNAVAILABLE);
    }

    @Test
    void aNodeWithoutAReleaseIsUnknownNeverUnsupported() {
        List<NodeFact> nodes = List.of(node("a", null, true), node("b", "garbage", true));
        ClusterFeatureDef def =
                ClusterFeatureDef.write("x.y", "Do it", "g", new Requirement.MinVersion("artemis", "2.40.0"));
        Entry e = one(def, artemis(Map.of("management.write", available()), nodes));
        assertThat(e.state()).isEqualTo(FeatureState.UNKNOWN);
        assertThat(e.visible()).isTrue();
    }

    @Test
    void anExtensionTheSystemDoesNotDeclareIsNotApplicable() {
        ClusterFeatureDef def = ClusterFeatureDef.read(
                "dead-letters", "Dead letters", "g", new Requirement.HasExtension("dead-letters"));
        assertThat(one(def, artemis(Map.of(), List.of())).state()).isEqualTo(FeatureState.AVAILABLE);
        assertThat(one(def, kafka(Map.of(), List.of())).state()).isEqualTo(FeatureState.NOT_APPLICABLE);
    }

    @Test
    void aFeatureOfAnotherSystemNamesThatSystemInWordsNotByItsId() {
        Facts kafka = new Facts(
                "kafka",
                "Apache Kafka",
                true,
                Set.of(),
                Set.of(),
                Set.of(),
                Map.of(),
                List.of(),
                id -> "artemis".equals(id) ? "Apache ActiveMQ Artemis" : id,
                Map.of());
        ClusterFeatureDef def =
                ClusterFeatureDef.write("x.y", "Do it", "g", new Requirement.MinVersion("artemis", "2.40.0"));

        Entry e = one(def, kafka);

        assertThat(e.state()).isEqualTo(FeatureState.NOT_APPLICABLE);
        assertThat(e.reason()).isEqualTo("This belongs to Apache ActiveMQ Artemis. This cluster runs Apache Kafka.");
    }
}
