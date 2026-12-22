package io.github.sudoitir.rahdar.platform.governance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The automaton of a pattern matches what the compiled pattern does, and says which patterns can meet. */
class NameSetTest {

    private static final List<String> NAMES = strings("abAc.\n", 5);

    /** Every string over the letters up to a length. */
    static List<String> strings(String letters, int length) {
        List<String> all = new ArrayList<>(List.of(""));
        int from = 0;
        for (int size = 1; size <= length; size++) {
            int to = all.size();
            for (int i = from; i < to; i++) {
                for (char c : letters.toCharArray()) {
                    all.add(all.get(i) + c);
                }
            }
            from = to;
        }
        return all;
    }

    private static String random(Random random, String letters, int length) {
        StringBuilder out = new StringBuilder();
        for (int i = random.nextInt(length) + 1; i > 0; i--) {
            out.append(letters.charAt(random.nextInt(letters.length())));
        }
        return out.toString();
    }

    @Test
    void itMatchesExactlyWhatTheCompiledPatternsMatch() {
        Random random = new Random(7);
        for (int i = 0; i < 150; i++) {
            String selector = random(random, "abA*.", 5);
            String destinations = random(random, "ab*#..", 6);
            Pattern selects = DestinationPattern.glob(selector);
            Pattern names = DestinationPattern.compile(destinations);
            NameSet selected = NameSet.ofSelector(selector);
            NameSet named = NameSet.ofDestinations(destinations);
            for (String name : NAMES) {
                if (selected.matches(name) != selects.matcher(name).matches()) {
                    assertThat(selector + " on " + name).isEqualTo("the same answer");
                }
                if (named.matches(name) != names.matcher(name).matches()) {
                    assertThat(destinations + " on " + name).isEqualTo("the same answer");
                }
            }
        }
    }

    @Test
    void twoWildcardsThatPartlyOverlapMeet() {
        assertThat(NameSet.together(List.of(NameSet.ofSelector("x-auth*"), NameSet.ofSelector("*token*"))))
                .containsExactlyInAnyOrder(0, 1, 2, 3);
        assertThat(NameSet.together(List.of(NameSet.ofSelector("x-auth"), NameSet.ofSelector("*token*"))))
                .containsExactlyInAnyOrder(0, 1, 2);
        assertThat(NameSet.together(List.of(NameSet.ofDestinations("orders.*"), NameSet.ofDestinations("#.eu"))))
                .contains(3);
        assertThat(NameSet.together(List.of(NameSet.ofDestinations("orders.*"), NameSet.ofDestinations("orders"))))
                .doesNotContain(3);
    }

    @Test
    void everyCombinationSomeNameHasIsFoundAndNoOther() {
        Random random = new Random(11);
        List<String> names = strings("abc", 7);
        for (int i = 0; i < 300; i++) {
            List<String> globs = List.of(random(random, "ab*", 3), random(random, "ab*", 3), random(random, "ab*", 3));
            Set<Integer> expected = new HashSet<>();
            List<Pattern> patterns =
                    globs.stream().map(DestinationPattern::glob).toList();
            for (String name : names) {
                int matched = 0;
                for (int g = 0; g < 3; g++) {
                    matched |= patterns.get(g).matcher(name).matches() ? 1 << g : 0;
                }
                expected.add(matched);
            }
            assertThat(NameSet.together(globs.stream().map(NameSet::ofSelector).toList()))
                    .as(globs.toString())
                    .isEqualTo(expected);
        }
    }

    @Test
    void aSearchGivenUpAnswersThatEverythingIsPossible() {
        List<NameSet> sets =
                List.of(NameSet.ofSelector("*a".repeat(120)), NameSet.ofSelector("*b".repeat(120)), NameSet.none());

        assertThat(NameSet.together(sets))
                .as("even that the one that matches nothing does")
                .hasSize(8);
    }
}
