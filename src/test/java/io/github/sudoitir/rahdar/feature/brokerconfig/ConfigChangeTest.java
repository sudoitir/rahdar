package io.github.sudoitir.rahdar.feature.brokerconfig;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument.AddressDecl;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument.AddressSettingDecl;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument.DivertDecl;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument.SecuritySettingDecl;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.NodePlan;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Op;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Section;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Step;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/** What an approver reads of a configuration change: each item, only what differs in it, and nothing secret. */
class ConfigChangeTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    private static BrokerConfigDocument doc(
            List<AddressDecl> addresses, List<AddressSettingDecl> settings, List<DivertDecl> diverts) {
        return new BrokerConfigDocument(1, addresses, settings, List.of(), diverts, List.of());
    }

    private static DivertDecl divert(String secret) {
        return new DivertDecl("copy", "orders", "audit", null, false, null, "com.acme.Sign", Map.of("key", secret));
    }

    private static Step step(Op op, String key, Map<String, Object> before, Map<String, Object> after) {
        return new Step(key + op, op, Section.ADDRESS_SETTING, key, before, after, false, "words");
    }

    private static NodePlan node(String name, Step... steps) {
        return new NodePlan(UUID.randomUUID(), name, true, null, List.of(steps));
    }

    private static Plan plan(NodePlan... nodes) {
        return new Plan(List.of(nodes), List.of(), List.of(), List.of(), "hash", 1, null);
    }

    @Test
    void aSaveSaysWhatIsAddedChangedAndRemovedAndLeavesOutWhatStays() {
        BrokerConfigDocument before = doc(
                List.of(new AddressDecl("old", Set.of("ANYCAST"), List.of())),
                List.of(new AddressSettingDecl("#", Map.of("maxSizeBytes", 10, "pageSizeBytes", 5))),
                List.of());
        BrokerConfigDocument after = new BrokerConfigDocument(
                1,
                List.of(),
                List.of(new AddressSettingDecl("#", Map.of("maxSizeBytes", 20, "pageSizeBytes", 5))),
                List.of(new SecuritySettingDecl("#", Map.of(PermissionType.SEND, Set.of("ops", "apps")))),
                List.of(),
                List.of());

        assertThat(ConfigChange.between(before, after, MAPPER))
                .containsExactly(
                        new ConfigChange("Security setting", "Security setting #", null, "SEND apps + ops"),
                        new ConfigChange("Address", "Address old", "routing types ANYCAST", null),
                        new ConfigChange("Address setting", "Address setting #", "maxSizeBytes 10", "maxSizeBytes 20"));
        assertThat(ConfigChange.between(after, after, MAPPER)).isEmpty();
    }

    @Test
    void whatATransformerIsConfiguredWithIsNeverWrittenOut() {
        List<ConfigChange> changes = ConfigChange.between(
                doc(List.of(), List.of(), List.of(divert("s3cret"))),
                doc(List.of(), List.of(), List.of(divert("0ther"))),
                MAPPER);
        List<ConfigChange> added = ConfigChange.between(
                BrokerConfigDocument.empty(), doc(List.of(), List.of(), List.of(divert("s3cret"))), MAPPER);

        assertThat(changes)
                .containsExactly(new ConfigChange(
                        "Divert", "Divert copy", "transformerProperties as before", "transformerProperties changed"));
        assertThat(added.toString()).contains("audit").doesNotContain("s3cret");
    }

    @Test
    void theSameWriteOnEveryNodeIsOneChangeAndAnotherNamesItsNodes() {
        Step both = step(Op.REPLACE, "#", Map.of("maxSizeBytes", 1, "other", 3), Map.of("maxSizeBytes", 2, "other", 3));
        Step one = step(Op.REMOVE, "orders", Map.of("maxSizeBytes", 9), Map.of("maxSizeBytes", 1));

        assertThat(ConfigChange.of(plan(node("a", both, one), node("b", both))))
                .containsExactly(
                        new ConfigChange("Address setting", "Address setting orders on a", "maxSizeBytes 9", null),
                        new ConfigChange("Address setting", "Address setting #", "maxSizeBytes 1", "maxSizeBytes 2"));
    }

    @Test
    void aRemovalOfWhatWasNotReadIsStillARemoval() {
        assertThat(ConfigChange.of(plan(node("a", step(Op.REMOVE, "#", Map.of(), Map.of())))))
                .containsExactly(new ConfigChange("Address setting", "Address setting #", "present", null));
    }

    @Test
    void aLongPlanIsCutAndCountsTheOthersByKindWhileItsKeyCoversThemAll() {
        List<ConfigChange> all = IntStream.range(0, 25)
                .mapToObj(i -> {
                    String kind = i < 22 ? "Address setting" : "Queue";
                    return new ConfigChange(kind, kind + " a" + i, null, "added");
                })
                .toList();
        List<ConfigChange> kept = ConfigChange.shown(all);

        List<DisplayRow> rows = ConfigChange.rows(kept, ConfigChange.rest(all));

        assertThat(rows)
                .hasSize(21)
                .last()
                .isEqualTo(DisplayRow.of("Not listed here", "2 address settings, 3 queues more"));
        assertThat(ConfigChange.rest(kept)).isNull();
        assertThat(ConfigChange.key("r", all)).isNotEqualTo(ConfigChange.key("r", kept));
    }

    @Test
    void whoMayDoWhatAndWhatIsRemovedOrLostComesBeforeEverythingElse() {
        Step[] steps = new Step[27];
        for (int i = 0; i < 24; i++) {
            steps[i] = step(Op.REPLACE, "a" + i, Map.of("redeliveryDelay", 1), Map.of("redeliveryDelay", 2));
        }
        steps[24] = step(Op.REPLACE, "loses", Map.of("maxDeliveryAttempts", 9), Map.of("maxDeliveryAttempts", 1));
        steps[25] = step(Op.REMOVE, "gone", Map.of("redeliveryDelay", 1), Map.of());
        steps[26] = new Step(
                "s", Op.REPLACE, Section.SECURITY_SETTING, "#", Map.of("send", "a"), Map.of("send", "b"), false, "w");

        assertThat(ConfigChange.shown(ConfigChange.of(plan(node("a", steps)))))
                .hasSize(20)
                .extracting(ConfigChange::item)
                .startsWith(
                        "Security setting #", "Address setting gone", "Address setting loses", "Address setting a0");
    }

    @Test
    void aValueThatIsCutSaysSoAndByHowMuchWhileTheKeyCoversTheRestOfIt() {
        List<ConfigChange> one = longValue("x");
        List<ConfigChange> other = longValue("y");

        assertThat(ConfigChange.shown(one).getFirst().to()).endsWith("x… (cut here, 119 more characters)");
        assertThat(ConfigChange.shown(one)).isEqualTo(ConfigChange.shown(other));
        assertThat(ConfigChange.key("r", one)).isNotEqualTo(ConfigChange.key("r", other));
    }

    private static List<ConfigChange> longValue(String end) {
        Map<String, Object> values = Map.of("deadLetterAddress", "x".repeat(500) + end);
        return ConfigChange.between(
                BrokerConfigDocument.empty(),
                doc(List.of(), List.of(new AddressSettingDecl("#", values)), List.of()),
                MAPPER);
    }
}
