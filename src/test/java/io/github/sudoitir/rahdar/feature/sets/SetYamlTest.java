package io.github.sudoitir.rahdar.feature.sets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.sudoitir.rahdar.feature.sets.SetYaml.Fields;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** What a set may be written with. Each refusal names the line and does not repeat the text. */
class SetYamlTest {

    private final SetMistakes mistakes = new SetMistakes();

    private Fields read(String text) {
        return SetYaml.read(SetProblem.SET, text, mistakes);
    }

    private List<SetProblem> problems() {
        SetInvalidException thrown = catchThrowableOfType(SetInvalidException.class, mistakes::throwIfAny);
        assertThat(thrown).as("mistakes").isNotNull();
        return thrown.problems();
    }

    private void refuses(String text, Integer line, String words) {
        read(text);
        assertThat(problems()).singleElement().satisfies(problem -> {
            assertThat(problem.line()).isEqualTo(line);
            assertThat(problem.message()).contains(words);
        });
    }

    @Test
    void aValueStaysWhatWasWritten() {
        Fields fields = read("a: 1.10\nb: yes\nc: ~\nd: \"null\"\n");

        mistakes.throwIfAny();
        assertThat(fields.get("a")).isEqualTo(new SetYaml.Text("1.10", 1));
        assertThat(fields.get("b")).isEqualTo(new SetYaml.Text("yes", 2));
        assertThat(fields.get("c")).isEqualTo(new SetYaml.Text(null, 3));
        assertThat(fields.get("d")).isEqualTo(new SetYaml.Text("null", 4));
    }

    @Test
    void anAliasIsRefusedWhereTheAnchorStands() {
        refuses("a: 1\nb: &all [x]\nc: *all\n", 2, "Anchors and aliases");
    }

    @Test
    void aBombIsRefusedAtItsFirstAnchor() {
        String bomb = "a0: &a0 [x, x, x, x, x, x, x, x, x, x]\n"
                + IntStream.range(1, 20)
                        .mapToObj(i ->
                                "a" + i + ": &a" + i + " [" + ("*a" + (i - 1) + ", ").repeat(9) + "*a" + (i - 1) + "]")
                        .collect(Collectors.joining("\n"));

        refuses(bomb, 1, "Anchors and aliases");
    }

    @Test
    void aTagIsRefused() {
        refuses("a: 1\nb: !!java.net.URL [\"https://example.com\"]\n", 2, "Tags");
    }

    @Test
    void aFieldWrittenTwiceNamesBothLines() {
        refuses("a: 1\nb: 2\na: 3\n", 3, "line 1 has it too");
    }

    @Test
    void deepNestingIsRefused() {
        refuses("a: " + "[".repeat(5_000) + "]".repeat(5_000), 1, "nested deeper");
    }

    @Test
    void aDocumentOverTheLimitIsNotRead() {
        refuses("a: " + "x".repeat(SetYaml.MAX_LENGTH), null, "longer than 1 MiB");
    }

    @Test
    void aLongValueIsRefused() {
        refuses("a: 1\nb: " + "x".repeat(SetYaml.MAX_TEXT + 1), 2, "longer than 4096");
    }

    @Test
    void aSecondDocumentIsRefused() {
        refuses("a: 1\n---\nb: 2\n", 2, "second document");
    }

    @Test
    void whatIsNotYamlNamesTheLineAndNotTheText() {
        read("a: 1\npassword: \"example\n");

        assertThat(problems()).singleElement().satisfies(problem -> {
            assertThat(problem.line()).isNotNull();
            assertThat(problem.message()).contains("not YAML").doesNotContain("example");
        });
    }

    @Test
    void aReferenceInBracesNeedsQuotes() {
        refuses("a: 1\nb: { c: ${size} }\n", 2, "needs quotes");
    }

    @Test
    void anEmptyDocumentIsAMistake() {
        read("");

        assertThat(problems()).hasSize(1);
    }
}
