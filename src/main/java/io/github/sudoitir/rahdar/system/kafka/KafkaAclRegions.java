package io.github.sudoitir.rahdar.system.kafka;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The names whose answers tell whether an account may use every name of a resource type. What Kafka's own authorizer
 * decides about a name depends only on which ACL patterns match it, so one name for each set of patterns that can match
 * is enough: each literal itself, and for each prefix a name that no longer prefix matches. The names no pattern but
 * {@code *} matches are asked about too, since the cluster may allow what no ACL names.
 */
final class KafkaAclRegions {

    private static final String ANY_NAME = "*";
    private static final String LETTERS = "abcdefghijklmnopqrstuvwxyz0123456789";

    private KafkaAclRegions() {}

    /** One name for each set of patterns that can match, the one that no listed pattern matches first. */
    static Set<String> names(Collection<String> literals, Collection<String> prefixes) {
        NavigableSet<String> sorted = new TreeSet<>(prefixes);
        Set<String> names = new LinkedHashSet<>();
        names.add(unused("", sorted));
        literals.stream().filter(l -> !l.isEmpty() && !l.equals(ANY_NAME)).forEach(names::add);
        for (String prefix : sorted) {
            if (!prefix.isEmpty()) {
                names.add(prefix);
                names.add(unused(prefix, sorted));
            }
        }
        return names;
    }

    /** A name nobody uses that starts with the prefix and with no longer one: its next character continues none. */
    private static String unused(String prefix, NavigableSet<String> prefixes) {
        Set<Character> taken = new HashSet<>();
        for (String longer : prefixes.tailSet(prefix, false)) {
            if (!longer.startsWith(prefix)) {
                break;
            }
            taken.add(longer.charAt(prefix.length()));
        }
        return prefix + free(taken) + UUID.randomUUID();
    }

    private static char free(Set<Character> taken) {
        int start = ThreadLocalRandom.current().nextInt(LETTERS.length());
        for (int i = 0; i < LETTERS.length(); i++) {
            char c = LETTERS.charAt((start + i) % LETTERS.length());
            if (!taken.contains(c)) {
                return c;
            }
        }
        char c = '!';
        while (taken.contains(c)) {
            c++;
        }
        return c;
    }
}
