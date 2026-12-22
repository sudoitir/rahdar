package io.github.sudoitir.rahdar.platform.governance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Which changes to the masking rules can show a value that is masked today. */
class MaskingExposureTest {

    private static final RuleFacts CUSTOMER = rule(null, "customerName", "PERSONAL", null, true);
    private static final RuleFacts TOKEN = rule(null, "*token*", "CREDENTIAL", null, true);

    private static RuleFacts rule(String pattern, String selector, String dataClass, String action, boolean enabled) {
        return new RuleFacts(pattern, "PROPERTY", selector, dataClass, action, enabled, false);
    }

    private static RuleFacts exception(boolean enabled) {
        return new RuleFacts("orders", "PROPERTY", "ref", "PHONE", "CLEAR", enabled, true);
    }

    private static boolean exposes(RuleFacts before, RuleFacts after, RuleFacts... others) {
        return MaskingExposure.exposes(before, after, List.of(others));
    }

    @Test
    void removingTurningOffAndWeakeningARuleExpose() {
        assertThat(exposes(CUSTOMER, null)).isTrue();
        assertThat(exposes(CUSTOMER, CUSTOMER.withEnabled(false))).isTrue();
        assertThat(exposes(CUSTOMER, rule(null, "customerName", "PERSONAL", "PARTIAL", true)))
                .isTrue();
        assertThat(exposes(TOKEN, rule(null, "*token*", "PERSONAL", "DROP", true)))
                .as("a credential is hidden from everyone, any other class is not")
                .isTrue();
    }

    @Test
    void aRuleThatNamesFewerValuesExposesTheRest() {
        assertThat(exposes(CUSTOMER, rule("orders.#", "customerName", "PERSONAL", null, true)))
                .isTrue();
        assertThat(exposes(CUSTOMER, rule(null, "name", "PERSONAL", null, true)))
                .isTrue();
        assertThat(exposes(rule("orders.#", "customerName", "PERSONAL", null, true), CUSTOMER))
                .isFalse();
    }

    @Test
    void addingTurningOnAndStrengtheningARuleDoNot() {
        assertThat(exposes(null, CUSTOMER)).isFalse();
        assertThat(exposes(CUSTOMER.withEnabled(false), CUSTOMER)).isFalse();
        assertThat(exposes(CUSTOMER, rule(null, "customerName", "PERSONAL", "DROP", true)))
                .isFalse();
        assertThat(exposes(CUSTOMER.withEnabled(false), null)).isFalse();
        assertThat(exposes(CUSTOMER, CUSTOMER, TOKEN)).isFalse();
    }

    @Test
    void aNewRuleThatTakesAFieldFromAStricterOneExposes() {
        RuleFacts partial = rule("orders", "sessionToken", "PERSONAL", "PARTIAL", true);

        assertThat(exposes(null, partial, TOKEN)).isTrue();
        assertThat(exposes(null, partial, TOKEN.withEnabled(false))).isFalse();
        assertThat(exposes(null, partial, CUSTOMER)).isFalse();
    }

    @Test
    void anExceptionExposesWhenItStartsAndNotWhenItEnds() {
        assertThat(exposes(null, exception(true))).isTrue();
        assertThat(exposes(exception(false), exception(true))).isTrue();
        assertThat(exposes(exception(true), exception(false))).isFalse();
        assertThat(exposes(exception(true), null)).isFalse();
        assertThat(exposes(exception(true), exception(true))).isFalse();
    }
}
