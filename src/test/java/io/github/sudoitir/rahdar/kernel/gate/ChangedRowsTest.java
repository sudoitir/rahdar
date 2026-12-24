package io.github.sudoitir.rahdar.kernel.gate;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChangedRowsTest {

    @Test
    void whatStaysAsItIsGetsNoRow() {
        DisplayRow target = DisplayRow.of("Environment", "production");
        DisplayRow colour = new DisplayRow("Colour", "teal", "red");
        DisplayRow gone = new DisplayRow("Note", "old", null);

        assertThat(ChangedRows.of(target, new DisplayRow("Name", "a", "a"), colour, gone))
                .containsExactly(target, colour, gone);

        List<DisplayRow> rows = new ArrayList<>();
        ChangedRows.add(rows, "Same", "a", "a");
        ChangedRows.add(rows, "None", null, null);
        ChangedRows.add(rows, "New", null, "a");
        assertThat(rows).containsExactly(new DisplayRow("New", null, "a"));
    }

    @Test
    void aMaskedValueIsComparedBeforeItIsMasked() {
        List<DisplayRow> rows = new ArrayList<>();
        ChangedRows.add(rows, "Same", "one", "one", _ -> "••••");
        ChangedRows.add(rows, "Key", "one", "two", _ -> "••••");
        ChangedRows.add(rows, "First", null, "two", _ -> "••••");

        assertThat(rows)
                .containsExactly(
                        new DisplayRow("Key", "••••", "a new value, not shown"), new DisplayRow("First", null, "••••"));
    }
}
