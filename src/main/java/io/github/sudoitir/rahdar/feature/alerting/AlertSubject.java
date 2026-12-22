package io.github.sudoitir.rahdar.feature.alerting;

import java.util.UUID;

/**
 * What an alert's key names: {@code subscription:orders}, {@code node:<uuid>}, {@code node:<uuid>/subscription:orders},
 * or something that is neither.
 */
record AlertSubject(String subscription, UUID nodeId) {

    private static final String NODE = "node:";
    private static final String SUBSCRIPTION = "subscription:";

    static AlertSubject of(String key) {
        String rest = key;
        UUID node = null;
        if (rest.startsWith(NODE)) {
            // Only up to the first slash: a subscription's name may hold more of them.
            int end = rest.indexOf('/');
            node = uuid(rest.substring(NODE.length(), end < 0 ? rest.length() : end));
            rest = end < 0 ? "" : rest.substring(end + 1);
        }
        return new AlertSubject(rest.startsWith(SUBSCRIPTION) ? rest.substring(SUBSCRIPTION.length()) : null, node);
    }

    private static UUID uuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException _) {
            return null;
        }
    }
}
