package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** One name for each set of ACL patterns that can match, so no rule on some names goes unasked. */
class KafkaAclRegionsTest {

    /** The prefixes that match a name: what an authorizer's answer can depend on, besides a literal of that name. */
    private static Set<String> matching(String name, List<String> prefixes) {
        Set<String> out = new TreeSet<>();
        prefixes.stream().filter(name::startsWith).forEach(out::add);
        return out;
    }

    @Test
    void withoutPatternsOnlyANameNobodyUsesIsAskedAbout() {
        assertThat(KafkaAclRegions.names(List.of("*"), List.of()))
                .singleElement()
                .satisfies(name -> assertThat(name).hasSizeGreaterThan(30));
    }

    @Test
    void aLiteralIsAskedAboutAsItIsAndAPrefixBothAsItselfAndContinued() {
        Set<String> names = KafkaAclRegions.names(List.of("payments-tx", "*"), List.of("billing-"));

        assertThat(names).hasSize(4).contains("payments-tx", "billing-").doesNotContain("*");
        assertThat(names).anyMatch(n -> n.startsWith("billing-") && n.length() > 30);
    }

    @Test
    void nestedPrefixesAreEachReachedWithoutTheLongerOnes() {
        List<String> prefixes = List.of("a", "ab", "abc", "ax", "b");

        Set<String> names = KafkaAclRegions.names(List.of(), prefixes);

        assertThat(names)
                .extracting(n -> matching(n, prefixes))
                .contains(
                        Set.of(),
                        Set.of("a"),
                        Set.of("a", "ab"),
                        Set.of("a", "ab", "abc"),
                        Set.of("a", "ax"),
                        Set.of("b"));
    }

    @Test
    void theUnusedNameEscapesAPrefixOnEveryLetterAndDigit() {
        List<String> prefixes = "abcdefghijklmnopqrstuvwxyz0123456789"
                .chars()
                .mapToObj(Character::toString)
                .toList();

        assertThat(KafkaAclRegions.names(List.of(), prefixes))
                .anyMatch(n -> matching(n, prefixes).isEmpty());
    }
}
