package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding.Evidence;
import io.github.sudoitir.rahdar.platform.clusters.SetupNotAssessed;
import io.github.sudoitir.rahdar.system.kafka.KafkaSetupRules.Partition;
import io.github.sudoitir.rahdar.system.kafka.KafkaSetupRules.Read;
import io.github.sudoitir.rahdar.system.kafka.KafkaSetupRules.Topic;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** What is a mistake in a Kafka setup, what is not, and what is only unknown. */
class KafkaSetupRulesTest {

    private static final Map<String, String> SOUND_BROKER = Map.of(
            "default.replication.factor", "3",
            "auto.create.topics.enable", "false",
            "min.insync.replicas", "2",
            "broker.rack", "a",
            "authorizer.class.name", "org.apache.kafka.metadata.authorizer.StandardAuthorizer",
            "listeners", "SASL_SSL://0.0.0.0:9093");

    @Test
    void aSoundClusterHasNoFindings() {
        assertThat(codes(read(3, List.of(topic("orders", 3, 2)), List.of(partition("orders", 3, 3)), SOUND_BROKER)))
                .isEmpty();
    }

    @Test
    void aTopicWithOneReplicaIsLostWithItsBroker() {
        KafkaSetupRules.Result result = read(3, List.of(topic("orders", 1, 1)), List.of(), SOUND_BROKER);

        assertThat(codes(result)).containsExactly(KafkaSetupRules.TOPIC_ONE_REPLICA);
        SetupFinding finding = result.findings().getFirst();
        assertThat(finding.title()).isEqualTo("1 topic has one replica");
        assertThat(finding.evidence()).containsExactly(new Evidence("orders", "replicas", "1"));
    }

    @Test
    void kafkasOwnTopicsAreNamedOnTheirOwn() {
        Topic offsets = new Topic("__consumer_offsets", 1, true, Map.of("min.insync.replicas", "1"));

        assertThat(codes(read(3, List.of(offsets), List.of(), SOUND_BROKER)))
                .containsExactly(KafkaSetupRules.INTERNAL_ONE_REPLICA);
    }

    @Test
    void oneBrokerIsOneFindingAndNotOneForEachTopic() {
        assertThat(codes(read(1, List.of(topic("orders", 1, 1)), List.of(), SOUND_BROKER)))
                .containsExactly(KafkaSetupRules.ONE_BROKER);
    }

    @Test
    void theMinimumLeavesOneReplicaToSpareAndNoMore() {
        assertThat(codes(read(3, List.of(topic("orders", 3, 3)), List.of(), SOUND_BROKER)))
                .containsExactly(KafkaSetupRules.NO_SPARE_REPLICA);
        assertThat(codes(read(3, List.of(topic("orders", 3, 1)), List.of(), SOUND_BROKER)))
                .containsExactly(KafkaSetupRules.MIN_ISR_ONE);
        // Two brokers cannot follow the advice without stopping writes at the first restart.
        assertThat(codes(read(2, List.of(topic("orders", 2, 1)), List.of(), SOUND_BROKER)))
                .isEmpty();
    }

    @Test
    void anUncleanElectionLosesRecords() {
        Topic orders = new Topic(
                "orders", 3, false, Map.of("min.insync.replicas", "2", "unclean.leader.election.enable", "true"));

        assertThat(codes(read(3, List.of(orders), List.of(), SOUND_BROKER)))
                .containsExactly(KafkaSetupRules.UNCLEAN_ELECTION);
    }

    @Test
    void partitionsThatRefuseWritesNowAreNamed() {
        KafkaSetupRules.Result result = read(
                3,
                List.of(topic("orders", 3, 2)),
                List.of(partition("orders", 3, 1), partition("orders", 3, 2)),
                SOUND_BROKER);

        assertThat(codes(result)).containsExactly(KafkaSetupRules.BELOW_MIN_ISR);
        assertThat(result.findings().getFirst().evidence())
                .containsExactly(new Evidence("orders/0", "in-sync replicas", "1 of 3, 2 needed"));
    }

    @Test
    void aFindingNamesTenTopicsAndCountsTheRest() {
        List<Topic> many =
                IntStream.range(0, 12).mapToObj(i -> topic("t" + i, 1, 1)).toList();

        SetupFinding finding = read(3, many, List.of(), SOUND_BROKER).findings().getFirst();

        assertThat(finding.title()).isEqualTo("12 topics have one replica");
        assertThat(finding.evidence()).hasSize(11).last().isEqualTo(new Evidence("and 2 more", "", ""));
    }

    @Test
    void anOpenClusterIsSaidToBeOpen() {
        Map<String, String> open = with(SOUND_BROKER, "listeners", "PLAINTEXT://:9092,SSL://:9093");
        open.put("authorizer.class.name", "");

        assertThat(codes(read(3, List.of(), List.of(), open)))
                .containsExactly(KafkaSetupRules.NO_AUTHORIZER, KafkaSetupRules.PLAINTEXT);
        assertThat(read(3, List.of(), List.of(), open).findings().getFirst().snippet())
                .as("a line to copy would lock everybody out")
                .isNull();
    }

    @Test
    void whatABrokerDoesNotReportIsNotTakenForUnset() {
        KafkaSetupRules.Result result =
                read(3, List.of(), List.of(), Map.of("log.retention.hours", "168", "min.insync.replicas", "2"));

        assertThat(result.findings()).isEmpty();
        assertThat(result.notAssessed())
                .extracting(SetupNotAssessed::code)
                .containsExactly(KafkaSetupRules.NO_AUTHORIZER, KafkaSetupRules.PLAINTEXT);

        Map<String, Map<String, String>> brokers =
                new TreeMap<>(Map.of("one", SOUND_BROKER, "two", Map.of("min.insync.replicas", "2")));
        assertThat(KafkaSetupRules.evaluate(new Read(3, true, List.of(), List.of(), brokers, Map.of()))
                        .findings())
                .isEmpty();
    }

    @Test
    void aMinimumAboveTheNumberOfReplicasRefusesNothing() {
        assertThat(codes(read(3, List.of(topic("orders", 1, 2)), List.of(partition("orders", 1, 1)), SOUND_BROKER)))
                .containsExactly(KafkaSetupRules.TOPIC_ONE_REPLICA);
    }

    @Test
    void twoBrokersAreNotToldToHoldThreeReplicas() {
        SetupFinding single = read(2, List.of(topic("orders", 1, 1)), List.of(), SOUND_BROKER)
                .findings()
                .getFirst();
        assertThat(single.recommendation()).startsWith("Give each topic two replicas");

        SetupFinding noSpare = read(2, List.of(topic("orders", 2, 2)), List.of(), SOUND_BROKER)
                .findings()
                .getFirst();
        assertThat(noSpare.recommendation()).startsWith("Add a third replica");
        assertThat(noSpare.snippet()).isNull();
    }

    @Test
    void topicsWhosePartitionsWereNotListedAreCounted() {
        KafkaSetupRules.Result result = read(
                3,
                List.of(topic("orders", 3, 2), topic("returns", 3, 2), topic("stock", 3, 2)),
                List.of(partition("orders", 3, 3)),
                SOUND_BROKER);

        assertThat(result.notAssessed())
                .extracting(SetupNotAssessed::reason)
                .containsExactly("The partitions of 2 topics were not read.");
    }

    @Test
    void aListenerIsJudgedByTheProtocolItsNameStandsFor() {
        assertThat(KafkaSetupRules.unencrypted(Map.of(
                        "listeners", "INTERNAL://:9091, CLIENT://:9092, SASL_PLAINTEXT://:9094",
                        "listener.security.protocol.map", "INTERNAL:PLAINTEXT,CLIENT:SASL_SSL")))
                .containsExactly("INTERNAL://:9091", "SASL_PLAINTEXT://:9094");
    }

    @Test
    void defaultsThatMakeUnsafeTopicsAreFound() {
        Map<String, String> loose = with(SOUND_BROKER, "default.replication.factor", "1");
        loose.put("auto.create.topics.enable", "true");
        loose.remove("broker.rack");

        assertThat(codes(read(3, List.of(), List.of(), loose)))
                .containsExactly(
                        KafkaSetupRules.DEFAULT_ONE_REPLICA, KafkaSetupRules.NO_RACK, KafkaSetupRules.AUTO_CREATE);
    }

    @Test
    void brokersThatDisagreeAreShownSideBySide() {
        Map<String, Map<String, String>> settings =
                new TreeMap<>(Map.of("one", SOUND_BROKER, "two", with(SOUND_BROKER, "min.insync.replicas", "1")));

        KafkaSetupRules.Result result =
                KafkaSetupRules.evaluate(new Read(3, true, List.of(), List.of(), settings, Map.of()));

        assertThat(codes(result)).containsExactly(KafkaSetupRules.BROKERS_DIFFER);
        assertThat(result.findings().getFirst().evidence())
                .containsExactly(
                        new Evidence("one", "min.insync.replicas", "2"),
                        new Evidence("two", "min.insync.replicas", "1"));
    }

    @Test
    void aClusterOnZooKeeperCannotGoToKafkaFour() {
        KafkaSetupRules.Result result = KafkaSetupRules.evaluate(
                new Read(3, false, List.of(), List.of(), new TreeMap<>(Map.of("one", SOUND_BROKER)), Map.of()));

        assertThat(codes(result)).containsExactly(KafkaSetupRules.ZOOKEEPER);
    }

    @Test
    void whatWasNotReadIsNeitherAFindingNorAPass() {
        KafkaSetupRules.Result result = KafkaSetupRules.evaluate(
                new Read(3, null, null, null, null, Map.of(Read.TOPICS, "refused", Read.SETTINGS, "refused too")));

        assertThat(result.findings()).isEmpty();
        assertThat(result.notAssessed())
                .extracting(SetupNotAssessed::code)
                .containsExactlyInAnyOrderElementsOf(KafkaSetupRules.CODES.stream()
                        .filter(code -> !code.equals(KafkaSetupRules.ONE_BROKER))
                        .toList());
        assertThat(result.skipped()).hasSize(KafkaSetupRules.CODES.size() - 1);
    }

    @Test
    void topicsWhoseSettingsAreRefusedAreCounted() {
        KafkaSetupRules.Result result = read(
                3,
                List.of(topic("orders", 3, 2), new Topic("secret", 3, false, null)),
                List.of(partition("secret", 3, 1)),
                SOUND_BROKER);

        assertThat(result.findings()).isEmpty();
        assertThat(result.notAssessed())
                .extracting(SetupNotAssessed::reason)
                .contains("1 of 2 topics did not let Rahdar's account read their settings.");
        // The others were judged, so what is not found on them is fixed.
        assertThat(result.skipped()).isEmpty();
    }

    private static KafkaSetupRules.Result read(
            int brokers, List<Topic> topics, List<Partition> partitions, Map<String, String> broker) {
        return KafkaSetupRules.evaluate(new Read(brokers, true, topics, partitions, Map.of("one", broker), Map.of()));
    }

    private static List<String> codes(KafkaSetupRules.Result result) {
        return result.findings().stream().map(SetupFinding::code).toList();
    }

    private static Topic topic(String name, int replicas, int minimum) {
        return new Topic(name, replicas, false, Map.of("min.insync.replicas", String.valueOf(minimum)));
    }

    private static Partition partition(String topic, int replicas, int inSync) {
        return new Partition(
                topic, topic + "/0", IntStream.range(0, replicas).boxed().collect(Collectors.toSet()), inSync);
    }

    private static Map<String, String> with(Map<String, String> settings, String name, String value) {
        Map<String, String> changed = new HashMap<>(settings);
        changed.put(name, value);
        return changed;
    }
}
