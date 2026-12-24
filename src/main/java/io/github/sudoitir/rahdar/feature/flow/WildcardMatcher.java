package io.github.sudoitir.rahdar.feature.flow;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Artemis' default address wildcard syntax (flow-visualization spec): words are delimited by
 * {@code .}, {@code *} matches exactly one word and {@code #} matches zero or more. A broker can
 * redefine these characters in {@code broker.xml}; that is not readable over management, so the
 * view states the assumption instead of guessing.
 */
final class WildcardMatcher {

    /** What ActiveMQ Classic writes, as the last word, for {@code #}. */
    private static final String REST = ">";

    private WildcardMatcher() {}

    static boolean isWildcard(String address) {
        return address != null
                && (address.contains("#")
                        || address.contains("*")
                        || address.equals(REST)
                        || address.endsWith("." + REST));
    }

    static boolean matches(String pattern, String address) {
        if (pattern == null || address == null) {
            return false;
        }
        return matches(words(pattern), words(address));
    }

    static String[] words(String address) {
        String[] words = address.split("\\.", -1);
        if (words[words.length - 1].equals(REST)) {
            words[words.length - 1] = "#";
        }
        return words;
    }

    /** What every address that matches begins with: the words before the first wildcard. */
    static String fixedStart(String[] pattern) {
        return Arrays.stream(pattern)
                .takeWhile(word -> !word.equals("#") && !word.equals("*"))
                .collect(Collectors.joining("."));
    }

    /** Going back only to the last {@code #} is enough, so a pattern with many of them stays cheap. */
    static boolean matches(String[] pattern, String[] words) {
        int i = 0;
        int j = 0;
        int hash = -1;
        int resume = 0;
        while (j < words.length) {
            if (i < pattern.length && pattern[i].equals("#")) {
                hash = i++;
                resume = j;
            } else if (i < pattern.length && (pattern[i].equals("*") || pattern[i].equals(words[j]))) {
                i++;
                j++;
            } else if (hash >= 0) {
                i = hash + 1;
                j = ++resume;
            } else {
                return false;
            }
        }
        while (i < pattern.length && pattern[i].equals("#")) {
            i++;
        }
        return i == pattern.length;
    }
}
