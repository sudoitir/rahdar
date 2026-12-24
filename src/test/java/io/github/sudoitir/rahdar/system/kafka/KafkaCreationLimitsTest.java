package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.clusters.CreationRefusedException.Violation;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules.Rules;
import java.util.List;
import org.junit.jupiter.api.Test;

class KafkaCreationLimitsTest {

    private static final long WEEK = 604_800_000L;
    private static final Rules RULES = new Rules(List.of(), false, 12, 3, WEEK);
    private static final ResourceId TOPIC = ResourceId.of("kafka.topic", "orders");

    private static Attributes topic(Object partitions, Object replicas, String policy, String retention) {
        Attributes.Builder out = Attributes.builder();
        if (partitions != null) {
            out.putRaw(KafkaKinds.PARTITIONS, partitions);
        }
        if (replicas != null) {
            out.putRaw(KafkaKinds.REPLICATION_FACTOR, replicas);
        }
        if (policy != null) {
            out.putRaw(KafkaKinds.CONFIG_PREFIX + "cleanup.policy", policy);
        }
        if (retention != null) {
            out.putRaw(KafkaKinds.CONFIG_PREFIX + "retention.ms", retention);
        }
        return out.build();
    }

    private static List<String> broken(Attributes attributes, Rules rules) {
        return new KafkaCreationLimits()
                .violations(TOPIC, attributes, rules).stream()
                        .map(Violation::field)
                        .toList();
    }

    @Test
    void aTopicWithinTheLimitsPasses() {
        assertThat(broken(topic(12L, 3L, "delete", "" + WEEK), RULES)).isEmpty();
        assertThat(broken(topic("12", "3", null, "1000"), RULES)).isEmpty();
        assertThat(broken(topic(null, null, null, null), Rules.NONE)).isEmpty();
    }

    @Test
    void everyLimitThatIsBrokenIsNamed() {
        assertThat(broken(topic(13L, 2L, "delete", "" + (WEEK + 1)), RULES))
                .containsExactly("partitions", "replicationFactor", "settings.retention.ms");
    }

    @Test
    void aValueLeftOutOrUnreadableIsNotTakenForAllowed() {
        assertThat(broken(topic(null, null, null, null), RULES))
                .containsExactly("partitions", "replicationFactor", "settings.retention.ms");
        assertThat(broken(topic("many", 3L, null, "1"), RULES)).containsExactly("partitions");
    }

    @Test
    void retentionForEverIsRefusedUnlessTheTopicIsOnlyCompacted() {
        assertThat(broken(topic(1L, 3L, "delete", "-1"), RULES)).containsExactly("settings.retention.ms");
        assertThat(broken(topic(1L, 3L, "compact,delete", "-1"), RULES)).containsExactly("settings.retention.ms");
        assertThat(broken(topic(1L, 3L, "compact", null), RULES)).isEmpty();
    }

    @Test
    void anotherKindHasNoTopicLimits() {
        assertThat(new KafkaCreationLimits()
                        .violations(ResourceId.of("rabbitmq.exchange", "/", "orders"), Attributes.empty(), RULES))
                .isEmpty();
    }
}
