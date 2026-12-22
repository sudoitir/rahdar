package io.github.sudoitir.rahdar.kernel.gate;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What a change saw, compared with what there is once it was held and written down in between. */
class SeenStateTest {

    private record Named(String name) {}

    @Test
    void aNameInAnotherUnicodeFormIsTheSameNameOnceHeld() {
        Named stored = new Named("cafe\u0301");
        Named held = JsonMapper.builder().build().readValue(CanonicalJson.write(stored), Named.class);

        assertThatCode(() -> SeenState.requireSame(held, stored)).doesNotThrowAnyException();
    }

    @Test
    void anythingElseIsAChange() {
        Named stored = new Named("a");
        Named other = new Named("b");

        assertThatThrownBy(() -> SeenState.requireSame(stored, other)).isInstanceOf(StalePreviewException.class);
        assertThatThrownBy(() -> SeenState.requireSame(null, other)).isInstanceOf(StalePreviewException.class);
        assertThatThrownBy(() -> SeenState.requireSame(stored, null)).isInstanceOf(StalePreviewException.class);
        assertThatCode(() -> SeenState.requireSame(null, null)).doesNotThrowAnyException();
    }
}
