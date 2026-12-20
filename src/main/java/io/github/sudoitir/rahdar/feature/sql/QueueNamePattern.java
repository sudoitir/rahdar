package io.github.sudoitir.rahdar.feature.sql;

import java.util.function.Predicate;

/**
 * Matches a {@code FROM} target against real queue names using the wildcard syntax of the
 * system the cluster runs, not SQL's. Artemis' is the default — {@code *} is exactly one
 * dot-delimited word and {@code #} is any number of them. An operator who has written {@code broker.xml}
 * address settings already knows this syntax, and borrowing SQL's {@code %} here
 * would leave two wildcard dialects in one product.
 *
 * <p>Public because retention has to answer the same question: which real queues an
 * index subscription's pattern claims. One matcher, or the index expires rows a
 * query would still have expected to find.
 */
public final class QueueNamePattern {

    private QueueNamePattern() {}

    static boolean isPattern(String pattern) {
        return pattern.indexOf('*') >= 0 || pattern.indexOf('#') >= 0;
    }

    /**
     * Each system's own wildcards in a {@code FROM} name: Kafka and RabbitMQ {@code *} any characters; ActiveMQ Classic
     * {@code *} one segment and {@code >} the rest; Artemis, and a system not known, {@code *} one word and {@code #}
     * any number of words. A lone {@code *} is every name on every system.
     */
    static boolean isPattern(String system, String pattern) {
        return switch (system == null ? "" : system) {
            case "kafka", "rabbitmq" -> pattern.indexOf('*') >= 0;
            case "activemq" -> pattern.indexOf('*') >= 0 || pattern.indexOf('>') >= 0;
            default -> isPattern(pattern);
        };
    }

    /**
     * A matcher for a pattern in a system's own wildcards; see {@link #isPattern(String, String)}. It is linear in the
     * length of the name and of the pattern, so a pattern such as {@code *a*a*a*b} cannot hold a thread on a long
     * name the way the same pattern as a regular expression could. Runs of the same wildcard count once.
     */
    static Predicate<String> matcher(String system, String pattern) {
        String dialect = system == null ? "" : system;
        boolean anyCharacters = dialect.equals("kafka") || dialect.equals("rabbitmq");
        boolean classic = dialect.equals("activemq");
        int[] tokens = new int[pattern.length()];
        int count = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            int token;
            if (c == '*') {
                token = anyCharacters ? ANY : WORD;
            } else if ((c == '#' && !anyCharacters && !classic) || (c == '>' && classic)) {
                token = ANY;
            } else {
                token = c;
            }
            if (token < 0x10000 || count == 0 || tokens[count - 1] != token) {
                tokens[count++] = token;
            }
        }
        int length = count;
        return name -> globMatches(tokens, length, name);
    }

    /** A wildcard token, above the range of a character. */
    private static final int ANY = 0x10000;

    private static final int WORD = 0x10001;

    private static boolean globMatches(int[] tokens, int count, String name) {
        int n = name.length();
        boolean[] previous = new boolean[n + 1];
        boolean[] current = new boolean[n + 1];
        previous[0] = true;
        for (int t = 0; t < count; t++) {
            int token = tokens[t];
            current[0] = previous[0] && token >= ANY;
            for (int j = 1; j <= n; j++) {
                char c = name.charAt(j - 1);
                if (token == ANY) {
                    current[j] = previous[j] || current[j - 1];
                } else if (token == WORD) {
                    current[j] = previous[j] || (current[j - 1] && c != '.');
                } else {
                    current[j] = previous[j - 1] && c == token;
                }
            }
            boolean[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[n];
    }

    /**
     * Whether a pattern names a queue, by its path (`vhost/name`, where a system has namespaces) or by its own name,
     * in the wildcards of the system the cluster runs.
     */
    public static boolean matchesQueue(String system, String pattern, String queueName) {
        return matches(system, pattern, queueName)
                || matches(system, pattern, queueName.substring(queueName.lastIndexOf('/') + 1));
    }

    public static boolean matches(String system, String pattern, String queueName) {
        if (!isPattern(system, pattern)) {
            return pattern.equals(queueName);
        }
        return matcher(system, pattern).test(queueName);
    }
}
