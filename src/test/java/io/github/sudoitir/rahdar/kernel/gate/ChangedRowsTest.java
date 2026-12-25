package io.github.sudoitir.rahdar.kernel.gate;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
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
    void aHiddenPartThatChangesBesideAVisibleOneIsSaid() {
        assertThat(said("//a/db?password=example&x=1", "//b/db?password=other-example&x=1"))
                .isEqualTo("//b/db?password=[redacted]&x=1 (a hidden part changed too)");
        assertThat(said("//a/db?password=example", "//b/db?password=example")).isEqualTo("//b/db?password=[redacted]");
        assertThat(said("//a/db?password=example", "//a/db?password=other-example"))
                .isEqualTo(ChangedRows.NOT_SHOWN);
        assertThat(said("//a/db", "//b/db?password=other-example")).isEqualTo("//b/db?password=[redacted]");
        assertThat(said("//a/db?password=example", "//b/db")).isEqualTo("//b/db");
        // A row that is stored masked is cleaned again when it is read, and reads the same.
        assertThat(said("//a/db?password=[redacted]", "//b/db?password=[redacted] (a hidden part changed too)"))
                .isEqualTo("//b/db?password=[redacted] (a hidden part changed too)");
    }

    private static String said(String before, String after) {
        return ChangedRows.said(new DisplayRow("URL", before, after), SecretRedactor::redact)
                .to();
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

    /** Who sent the value reads this row, so a right guess of the hidden part may not read differently from a wrong one. */
    @Test
    void aSentValueNeverSaysWhetherItsHiddenPartIsTheStoredOne() {
        String stored = "jdbc:mysql://db/a?password=before-example";
        String sameAddress = "jdbc:mysql://db/a?password=";
        String otherAddress = "jdbc:mysql://other/a?password=";
        for (String address : List.of(sameAddress, otherAddress)) {
            assertThat(ChangedRows.sent(
                            new DisplayRow("url", stored, address + "before-example"), SecretRedactor::redact))
                    .isEqualTo(ChangedRows.sent(
                            new DisplayRow("url", stored, address + "after-example"), SecretRedactor::redact));
        }
        assertThat(ChangedRows.sent(new DisplayRow("url", stored, stored), SecretRedactor::redact)
                        .to())
                .isEqualTo(ChangedRows.NOT_SHOWN);
        assertThat(ChangedRows.sent(new DisplayRow("tasks.max", "1", "4"), SecretRedactor::redact))
                .isEqualTo(new DisplayRow("tasks.max", "1", "4"));
    }

    @Test
    void theHiddenPartsAreWhatTheMasksStandFor() {
        String value = "jdbc:mysql://db/a?password=before-example&ssl=true";

        assertThat(ChangedRows.hiddenParts(value, SecretRedactor.redact(value))).containsExactly("before-example");
        assertThat(ChangedRows.hiddenParts("a", "a")).isEmpty();
        assertThat(ChangedRows.hiddenParts("abc", "unlike it")).containsExactly("abc");
    }
}
