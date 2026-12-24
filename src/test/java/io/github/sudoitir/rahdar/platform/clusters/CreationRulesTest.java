package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.kernel.settings.SettingDef;
import io.github.sudoitir.rahdar.platform.clusters.CreationRefusedException.Violation;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules.Rules;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreationRulesTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Rules NAMES = new Rules(List.of("*.*.#", "legacy.#"), true, null, null, null);

    @Test
    void nothingIsLimitedByDefault() {
        List<SettingDef> defs = new CreationSettings().settings();

        assertThat(defs).extracting(d -> d.defaultValue().get()).containsExactly("", "false", "0", "0", "forever", "");
        assertThatCode(() -> CreationRulesFixture.none().requireName(CLUSTER, "name", "Any Name"))
                .doesNotThrowAnyException();
    }

    @Test
    void aNameMustMatchOnePatternAndTheCase() {
        CreationRules rules = CreationRulesFixture.of(NAMES);

        assertThat(rules.allowsName(CLUSTER, "payments.orders")).isTrue();
        assertThat(rules.allowsName(CLUSTER, "legacy.x")).isTrue();
        assertThat(rules.allowsName(CLUSTER, "orders")).isFalse();
        assertThat(rules.allowsName(CLUSTER, "Payments.orders")).isFalse();
        assertThatThrownBy(() -> rules.requireName(CLUSTER, "name", "Orders"))
                .isInstanceOfSatisfying(CreationRefusedException.class, e -> {
                    assertThat(e.type()).isEqualTo(ClustersProblems.CREATION_RULE);
                    assertThat(e.violations())
                            .hasSize(2)
                            .allMatch(v -> v.field().equals("name"));
                });
    }

    @Test
    void aSystemsLimitsAreReportedBesideTheName() {
        CreationRules rules =
                CreationRulesFixture.of(NAMES, (_, _, _) -> List.of(new Violation("partitions", "Too many.")));

        assertThatThrownBy(() -> rules.require(CLUSTER, ResourceId.of("kafka.topic", "orders"), Attributes.empty()))
                .isInstanceOfSatisfying(
                        CreationRefusedException.class,
                        e -> assertThat(e.violations())
                                .extracting(Violation::field)
                                .containsExactly("name", "partitions"));
    }

    @Test
    void onlyAnExemptEnvironmentIsLeftAlone() {
        var settings = CreationRulesFixture.settings(NAMES, "Development, test");

        assertThat(CreationRulesFixture.of(settings, CreationRulesFixture.inEnvironment("development"))
                        .of(CLUSTER))
                .isEqualTo(Rules.NONE);
        assertThat(CreationRulesFixture.of(settings, CreationRulesFixture.inEnvironment("production"))
                        .of(CLUSTER))
                .isEqualTo(NAMES);
        // An environment that was renamed, or a cluster in none, is held to the rules.
        assertThat(CreationRulesFixture.of(settings, CreationRulesFixture.inEnvironment(null))
                        .of(CLUSTER))
                .isEqualTo(NAMES);
    }

    @Test
    void aRetentionThatMillisecondsCannotHoldIsRefusedWhenItIsSet() {
        SettingDef retention = new CreationSettings()
                .settings().stream()
                        .filter(d -> d.key().equals(CreationSettings.MAX_RETENTION))
                        .findFirst()
                        .orElseThrow();

        for (String value : List.of("999999999999d", "PT0.0000001S")) {
            assertThatThrownBy(() -> retention.check().accept(value))
                    .as(value)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatCode(() -> retention.check().accept("7d")).doesNotThrowAnyException();
        assertThatCode(() -> retention.check().accept("forever")).doesNotThrowAnyException();
    }

    @Test
    void aPatternThatDoesNotParseIsRefusedWhenItIsSet() {
        SettingDef patterns = new CreationSettings().settings().getFirst();

        assertThatThrownBy(() -> patterns.check().accept("orders-*"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("whole word");
        assertThatCode(() -> patterns.check().accept("*.*.#, legacy.#")).doesNotThrowAnyException();
    }
}
