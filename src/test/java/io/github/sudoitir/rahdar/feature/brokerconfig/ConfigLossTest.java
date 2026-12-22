package io.github.sudoitir.rahdar.feature.brokerconfig;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Op;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Section;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Step;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Which changes of a plan can lose messages, delete something or stop it flowing. */
class ConfigLossTest {

    private static Step step(Section section, Map<String, Object> before, Map<String, Object> after) {
        return new Step("id", Op.REPLACE, section, "orders", before, after, false, "words");
    }

    private static Arguments setting(String key, Object from, Object to) {
        return Arguments.of(
                Section.ADDRESS_SETTING,
                from == null ? Map.of() : Map.of(key, from),
                to == null ? Map.of() : Map.of(key, to));
    }

    private static Arguments queue(String key, Object from, Object to) {
        return Arguments.of(Section.QUEUE, Map.of("name", "q", key, from), Map.of("name", "q", key, to));
    }

    static Stream<Arguments> losing() {
        return Stream.of(
                setting("pageFullMessagePolicy", null, "DROP"),
                setting("addressFullMessagePolicy", "PAGE", "DROP"),
                setting("addressFullMessagePolicy", "PAGE", "BLOCK"),
                setting("defaultRingSize", -1, 100),
                setting("defaultPurgeOnNoConsumers", false, true),
                setting("expiryDelay", -1, 1000),
                setting("maxDeliveryAttempts", 10, 1),
                setting("maxDeliveryAttempts", -1, 10),
                setting("deadLetterAddress", "DLQ", "OTHER"),
                setting("deadLetterAddress", "DLQ", null),
                setting("expiryAddress", "EXP", null),
                setting("autoDeleteQueues", false, true),
                setting("redistributionDelay", 0, -1),
                setting("aSettingOfALaterRelease", 1, 2),
                queue("ring-size", -1, 10),
                queue("purge-on-no-consumers", false, true),
                queue("filter-string", "a = 1", "a = 2"),
                Arguments.of(
                        Section.ADDRESS_SETTING,
                        Map.of("maxSizeBytes", 100, "addressFullMessagePolicy", "DROP"),
                        Map.of("maxSizeBytes", 10, "addressFullMessagePolicy", "DROP")),
                Arguments.of(Section.SECURITY_SETTING, Map.of("send", "a,b"), Map.of("send", "a")),
                Arguments.of(Section.ADDRESS, Map.of("routing-types", "ANYCAST"), Map.of("routing-types", "MULTICAST")),
                Arguments.of(Section.BRIDGE, Map.of(), Map.of("name", "b")),
                Arguments.of(Section.DIVERT, Map.of(), Map.of("exclusive", true)));
    }

    @ParameterizedTest
    @MethodSource("losing")
    void whatCanLoseSomethingIsNamed(Section section, Map<String, Object> before, Map<String, Object> after) {
        assertThat(ConfigLoss.of(step(section, before, after))).isNotEmpty();
    }

    static Stream<Arguments> safe() {
        return Stream.of(
                setting("maxDeliveryAttempts", 1, 10),
                setting("deadLetterAddress", null, "DLQ"),
                setting("redeliveryDelay", 0, 500),
                setting("redeliveryMultiplier", 1.0, 2.5),
                setting("maxSizeBytes", 10, 100),
                setting("maxSizeBytes", 100, 10),
                setting("addressFullMessagePolicy", "DROP", "PAGE"),
                setting("defaultRingSize", 10, -1),
                setting("autoDeleteQueues", true, false),
                queue("ring-size", 10, -1),
                queue("max-consumers", 1, 5),
                Arguments.of(Section.QUEUE, Map.of(), Map.of("name", "q", "ring-size", 5)),
                Arguments.of(Section.SECURITY_SETTING, Map.of("send", "a"), Map.of("send", "a,b")),
                Arguments.of(Section.ADDRESS, Map.of(), Map.of("routing-types", "ANYCAST")),
                Arguments.of(Section.DIVERT, Map.of(), Map.of("exclusive", false)));
    }

    @ParameterizedTest
    @MethodSource("safe")
    void whatIsKnownToLoseNothingIsNot(Section section, Map<String, Object> before, Map<String, Object> after) {
        assertThat(ConfigLoss.of(step(section, before, after))).isEmpty();
    }

    @Test
    void aRemovalAlwaysIsAndWhatIsAlreadyThereNeverIs() {
        assertThat(ConfigLoss.of(new Step("i", Op.REMOVE, Section.DIVERT, "d", Map.of(), Map.of(), false, "w")))
                .isNotEmpty();
        assertThat(ConfigLoss.of(new Step("i", Op.ADD, Section.BRIDGE, "b", Map.of(), Map.of(), true, "w")))
                .isEmpty();
    }
}
