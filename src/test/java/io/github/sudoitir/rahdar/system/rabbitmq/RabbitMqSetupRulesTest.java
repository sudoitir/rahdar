package io.github.sudoitir.rahdar.system.rabbitmq;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding.Evidence;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqSetupRules.Feature;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqSetupRules.Queue;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqSetupRules.Read;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqSetupRules.Type;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** What is a mistake in a RabbitMQ setup, what stands in the way of its upgrade, and what is neither. */
class RabbitMqSetupRulesTest {

    @Test
    void aSoundClusterHasNoFindings() {
        assertThat(codes(read(3, quorum("sales/orders", 3), exclusive("sales/amq.gen-1"))))
                .isEmpty();
    }

    @Test
    void aDurableClassicQueueLivesOnOneNode() {
        RabbitMqSetupRules.Result result = read(3, classic("sales/orders", 1), classic("sales/mirrored", 2));

        assertThat(codes(result)).containsExactly(RabbitMqSetupRules.ONE_COPY);
        assertThat(result.findings().getFirst().evidence())
                .containsExactly(new Evidence("sales/orders", "type", "classic, 1 copy"));
        // With fewer nodes there is no better place for it.
        assertThat(codes(read(1, classic("sales/orders", 1)))).isEmpty();
    }

    @Test
    void twoNodesAreNoSaferThanOne() {
        assertThat(codes(read(2, classic("sales/orders", 1), quorum("sales/audit", 2))))
                .containsExactly(RabbitMqSetupRules.TWO_NODES);
    }

    @Test
    void aQuorumQueueNeedsThreeMembers() {
        assertThat(codes(read(3, quorum("sales/orders", 2), quorum("sales/audit", 3))))
                .containsExactly(RabbitMqSetupRules.QUORUM_TOO_SMALL);
        // Members that were not listed are not known, and not missing.
        assertThat(codes(read(3, quorum("sales/orders", 0)))).isEmpty();
    }

    @Test
    void aQueueThatIsNeitherDurableNorExclusiveIsLostAtARestart() {
        RabbitMqSetupRules.Result result = read(3, new Queue("sales/tmp", Type.CLASSIC, false, false, 1));

        assertThat(codes(result)).containsExactly(RabbitMqSetupRules.TRANSIENT);
        assertThat(result.findings().getFirst().title()).isEqualTo("1 queue is neither durable nor exclusive");
    }

    @Test
    void whatBlocksTheNextUpgradeIsNamedWithWhatToDo() {
        RabbitMqSetupRules.Result result = RabbitMqSetupRules.evaluate(new Read(
                3,
                Map.of("a", "3.13.7", "b", "3.13.7"),
                List.of(),
                Set.of("ops"),
                List.of("quorum_queue_non_voters"),
                List.of(new Feature("classic_queue_mirroring", "permitted_by_default")),
                Map.of()));

        assertThat(codes(result)).containsExactly(RabbitMqSetupRules.FLAGS_OFF, RabbitMqSetupRules.DEPRECATED);
        assertThat(result.findings().getLast().recommendation()).contains("quorum queues");
        assertThat(result.findings().getLast().evidence())
                .containsExactly(new Evidence("classic_queue_mirroring", "phase", "permitted by default"));
    }

    @Test
    void differentReleasesAndTheGuestUserAreFound() {
        RabbitMqSetupRules.Result result = RabbitMqSetupRules.evaluate(new Read(
                3,
                Map.of("a", "4.3.1", "b", "4.4.0"),
                List.of(),
                Set.of("guest", "ops"),
                List.of(),
                List.of(),
                Map.of()));

        assertThat(codes(result)).containsExactly(RabbitMqSetupRules.VERSIONS_DIFFER, RabbitMqSetupRules.GUEST);
    }

    @Test
    void aFindingNamesTenQueuesAndCountsTheRest() {
        Queue[] many =
                IntStream.range(0, 12).mapToObj(i -> classic("sales/q" + i, 1)).toArray(Queue[]::new);

        assertThat(read(3, many).findings().getFirst().evidence())
                .hasSize(11)
                .last()
                .isEqualTo(new Evidence("and 2 more", "", ""));
    }

    @Test
    void whatWasNotReadIsNeitherAFindingNorAPass() {
        RabbitMqSetupRules.Result result = RabbitMqSetupRules.evaluate(
                new Read(3, Map.of(), null, null, null, null, Map.of(Read.USERS, "needs the administrator tag")));

        assertThat(result.findings()).isEmpty();
        assertThat(result.notAssessed()).hasSize(8);
        assertThat(result.skipped())
                .containsExactlyInAnyOrder(
                        RabbitMqSetupRules.ONE_COPY,
                        RabbitMqSetupRules.QUORUM_TOO_SMALL,
                        RabbitMqSetupRules.TRANSIENT,
                        RabbitMqSetupRules.GUEST,
                        RabbitMqSetupRules.FLAGS_OFF,
                        RabbitMqSetupRules.MNESIA,
                        RabbitMqSetupRules.VERSIONS_DIFFER,
                        RabbitMqSetupRules.DEPRECATED);
    }

    @Test
    void theMetadataStoreIsMovedOnItsOwnAndNeverByEnablingAll() {
        RabbitMqSetupRules.Result result = RabbitMqSetupRules.evaluate(new Read(
                1,
                Map.of("a", "4.2.0"),
                List.of(),
                Set.of("ops"),
                List.of("khepri_db", "one", "two"),
                List.of(),
                Map.of()));

        assertThat(codes(result)).containsExactly(RabbitMqSetupRules.MNESIA, RabbitMqSetupRules.FLAGS_OFF);
        assertThat(result.findings().getLast().snippet())
                .isEqualTo("rabbitmqctl enable_feature_flag one\nrabbitmqctl enable_feature_flag two");
        assertThat(result.findings().getLast().evidence())
                .extracting(Evidence::node)
                .containsExactly("one", "two");
    }

    @Test
    void transientQueuesAreOneFindingAndNotTwo() {
        List<Feature> inUse = List.of(new Feature("transient_nonexcl_queues", "denied_by_default"));
        List<Queue> queues = List.of(new Queue("sales/tmp", Type.CLASSIC, false, false, 1));

        assertThat(codes(RabbitMqSetupRules.evaluate(
                        new Read(1, Map.of("a", "4.4.0"), queues, Set.of(), List.of(), inUse, Map.of()))))
                .containsExactly(RabbitMqSetupRules.TRANSIENT);
        assertThat(codes(RabbitMqSetupRules.evaluate(
                        new Read(1, Map.of("a", "4.4.0"), null, Set.of(), List.of(), inUse, Map.of()))))
                .containsExactly(RabbitMqSetupRules.DEPRECATED);
    }

    @Test
    void aNodeThatIsDownMayBeTheOneWithTheOtherRelease() {
        assertThat(RabbitMqSetupRules.evaluate(
                                new Read(2, Map.of("a", "4.4.0"), List.of(), Set.of(), List.of(), List.of(), Map.of()))
                        .skipped())
                .containsExactly(RabbitMqSetupRules.VERSIONS_DIFFER);
    }

    @Test
    void withoutTheNodesNothingIsSaidThatDependsOnTheirNumber() {
        RabbitMqSetupRules.Result result = RabbitMqSetupRules.evaluate(
                new Read(0, Map.of(), List.of(classic("sales/orders", 1)), Set.of(), List.of(), List.of(), Map.of()));

        assertThat(result.findings()).isEmpty();
        assertThat(result.skipped())
                .containsExactlyInAnyOrder(
                        RabbitMqSetupRules.TWO_NODES,
                        RabbitMqSetupRules.VERSIONS_DIFFER,
                        RabbitMqSetupRules.ONE_COPY,
                        RabbitMqSetupRules.QUORUM_TOO_SMALL);
    }

    private static RabbitMqSetupRules.Result read(int nodes, Queue... queues) {
        return RabbitMqSetupRules.evaluate(
                new Read(nodes, Map.of("a", "4.4.0"), List.of(queues), Set.of("ops"), List.of(), List.of(), Map.of()));
    }

    private static List<String> codes(RabbitMqSetupRules.Result result) {
        return result.findings().stream().map(SetupFinding::code).toList();
    }

    private static Queue classic(String name, int copies) {
        return new Queue(name, Type.CLASSIC, true, false, copies);
    }

    private static Queue exclusive(String name) {
        return new Queue(name, Type.CLASSIC, false, true, 1);
    }

    private static Queue quorum(String name, int members) {
        return new Queue(name, Type.QUORUM, true, false, members);
    }
}
