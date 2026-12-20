package io.github.sudoitir.rahdar.feature.sql;

import java.util.regex.Pattern;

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

    static Pattern compile(String pattern) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            switch (c) {
                case '*' -> regex.append("[^.]*");
                case '#' -> regex.append(".*");
                default -> regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString());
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

    /** The expression for a pattern in a system's own wildcards; see {@link #isPattern(String, String)}. */
    static Pattern compile(String system, String pattern) {
        String dialect = system == null ? "" : system;
        if (!dialect.equals("kafka") && !dialect.equals("rabbitmq") && !dialect.equals("activemq")) {
            return compile(pattern);
        }
        boolean anyCharacters = !dialect.equals("activemq");
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '*') {
                regex.append(anyCharacters ? ".*" : "[^.]*");
            } else if (c == '>' && !anyCharacters) {
                regex.append(".*");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString());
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
        return compile(system, pattern).matcher(queueName).matches();
    }
}
