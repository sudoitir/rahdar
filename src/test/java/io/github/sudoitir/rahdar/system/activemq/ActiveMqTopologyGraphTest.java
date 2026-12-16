package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Designation;
import io.github.sudoitir.openbroker.model.Membership;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.NodeFunction;
import io.github.sudoitir.openbroker.model.Serving;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyGroupKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasure;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasureKey;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import io.github.sudoitir.rahdar.system.activemq.ActiveMqTopologyGraph.Seen;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The pair is one group; each node shows what it reported, and a split or a silent pair is drawn as one. */
class ActiveMqTopologyGraphTest {

    private static final Instant AT = Instant.parse("2026-12-16T12:00:00Z");

    private static Seen node(String name, Serving serving) {
        Attributes attributes = Attributes.builder()
                .put(MetricKeys.NODE_STORE_USED, MetricValue.estimate(400.0))
                .put(MetricKeys.NODE_STORE_LIMIT, MetricValue.exact(1000))
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.estimate(50.0))
                .put(MetricKeys.NODE_MEMORY_LIMIT, MetricValue.exact(100))
                .build();
        NodeDescription description = new NodeDescription(
                NodeId.of(name),
                "broker",
                new Membership(Optional.of("shared-store"), Designation.NONE, serving, Optional.empty()),
                Set.of(NodeFunction.BROKER),
                List.of(),
                Optional.of("6.4.0"),
                List.of(),
                attributes,
                Optional.empty());
        return new Seen(name, UUID.nameUUIDFromBytes(name.getBytes()), "tcp://" + name + ":61616", description, null);
    }

    private static Seen silent(String name) {
        return new Seen(
                name,
                UUID.nameUUIDFromBytes(name.getBytes()),
                "tcp://" + name + ":61616",
                null,
                "the broker could not be reached");
    }

    private static TopologyNode named(TopologyGraphView view, String name) {
        return view.nodes().stream()
                .filter(n -> n.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aHealthyPairIsOneGroupWithOneServingAndOneStandby() {
        TopologyGraphView view =
                ActiveMqTopologyGraph.build(List.of(node("a", Serving.ACTIVE), node("b", Serving.STANDBY)), AT);

        assertThat(view.system()).isEqualTo("activemq");
        assertThat(view.groups()).singleElement().satisfies(group -> {
            assertThat(group.kind()).isEqualTo(TopologyGroupKind.PAIR);
            assertThat(group.tone()).isEqualTo(TopologyTone.OK);
        });
        assertThat(named(view, "a").mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(named(view, "a").state()).isEqualTo("Serving");
        assertThat(named(view, "b").mark()).isEqualTo(TopologyMark.STANDBY);
        assertThat(view.complete()).isTrue();
        assertThat(view.attention()).isEmpty();
        assertThat(view.edges()).isEmpty();
    }

    @Test
    void theServingNodeShowsItsStoreAndMemoryLoad() {
        TopologyGraphView view =
                ActiveMqTopologyGraph.build(List.of(node("a", Serving.ACTIVE), node("b", Serving.STANDBY)), AT);

        List<TopologyMeasure> serving = named(view, "a").measures();
        TopologyMeasure store = serving.stream()
                .filter(m -> m.key() == TopologyMeasureKey.DISK)
                .findFirst()
                .orElseThrow();
        assertThat(store.label()).isEqualTo("Store used");
        assertThat(store.value()).isEqualTo(400.0);
        assertThat(store.limit()).isEqualTo(1000.0);
        TopologyMeasure memory = serving.stream()
                .filter(m -> m.key() == TopologyMeasureKey.MEMORY)
                .findFirst()
                .orElseThrow();
        assertThat(memory.value()).isEqualTo(50.0);
        assertThat(memory.limit()).isEqualTo(100.0);
        // A standby serves no client: its figures say nothing about the pair.
        assertThat(named(view, "b").measures().stream()
                        .filter(m -> m.key() == TopologyMeasureKey.DISK)
                        .findFirst()
                        .orElseThrow()
                        .value())
                .isNull();
    }

    @Test
    void twoServingNodesAreADangerousSplitPair() {
        TopologyGraphView view =
                ActiveMqTopologyGraph.build(List.of(node("a", Serving.ACTIVE), node("b", Serving.ACTIVE)), AT);

        assertThat(view.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(view.groups().getFirst().words()).isEqualTo("Two nodes serve one store");
        assertThat(named(view, "a").mark()).isEqualTo(TopologyMark.SPLIT);
        assertThat(named(view, "b").mark()).isEqualTo(TopologyMark.SPLIT);
        assertThat(view.strip().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(view.attention()).extracting(a -> a.id()).contains(ActiveMqTopologyGraph.PAIR_GROUP);
    }

    @Test
    void aStandbyThatIsDownIsAWarningAndTheViewIsIncomplete() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(List.of(node("a", Serving.ACTIVE), silent("b")), AT);

        assertThat(named(view, "b").mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(named(view, "b").tone()).isEqualTo(TopologyTone.WARN);
        assertThat(view.complete()).isFalse();
        assertThat(view.incompleteReason()).isEqualTo("1 of 2 nodes did not answer.");
        assertThat(view.strip().answered()).isEqualTo(1);
        assertThat(view.strip().total()).isEqualTo(2);
    }

    @Test
    void aPairWhereNothingServesIsDanger() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(List.of(node("a", Serving.STANDBY), silent("b")), AT);

        assertThat(view.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(named(view, "b").tone()).isEqualTo(TopologyTone.DANGER);
    }

    @Test
    void aSingleBrokerIsNotCalledAPair() {
        TopologyGraphView view = ActiveMqTopologyGraph.build(List.of(node("a", Serving.ACTIVE)), AT);

        assertThat(view.groups().getFirst().label()).isEqualTo("Broker");
    }
}
