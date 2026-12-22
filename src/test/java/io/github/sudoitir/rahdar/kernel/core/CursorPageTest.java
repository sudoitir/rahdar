package io.github.sudoitir.rahdar.kernel.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** A page read by cursor: the size a caller may ask for, and what says that another page follows. */
class CursorPageTest {

    @Test
    void anAbsentSizeIsFiftyAndOneOutOfRangeIsRefused() {
        assertThat(CursorPage.size(null)).isEqualTo(50);
        assertThat(CursorPage.size(1)).isEqualTo(1);
        assertThat(CursorPage.size(500)).isEqualTo(500);
        assertThatThrownBy(() -> CursorPage.size(0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CursorPage.size(501))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("size must be between 1 and 500.");
    }

    @Test
    void aPageHasANextOneWhileItHasACursorAndMappingKeepsBoth() {
        CursorPage<String> page = CursorPage.of(List.of(1, 2), 2, "c").map(String::valueOf);

        assertThat(page.data()).containsExactly("1", "2");
        assertThat(page.hasNext()).isTrue();
        assertThat(page.next()).isEqualTo("c");
        assertThat(CursorPage.of(List.of(1), 2, null).hasNext()).isFalse();
    }
}
