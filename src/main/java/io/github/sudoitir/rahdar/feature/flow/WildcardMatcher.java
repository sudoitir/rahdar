package io.github.sudoitir.rahdar.feature.flow;

/**
 * Artemis' default address wildcard syntax (flow-visualization spec): words are delimited by
 * {@code .}, {@code *} matches exactly one word and {@code #} matches zero or more. A broker can
 * redefine these characters in {@code broker.xml}; that is not readable over management, so the
 * view states the assumption instead of guessing.
 */
final class WildcardMatcher {

    private WildcardMatcher() {}

    static boolean isWildcard(String address) {
        return address != null && (address.contains("#") || address.contains("*"));
    }

    static boolean matches(String pattern, String address) {
        if (pattern == null || address == null) {
            return false;
        }
        return match(pattern.split("\\.", -1), address.split("\\.", -1));
    }

    /** Going back only to the last {@code #} is enough, so a pattern with many of them stays cheap. */
    private static boolean match(String[] pattern, String[] words) {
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
