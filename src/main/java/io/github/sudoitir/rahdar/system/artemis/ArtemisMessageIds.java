package io.github.sudoitir.rahdar.system.artemis;

import java.util.List;

/** Message ids cross Rahdar as opaque text; Artemis numbers them, so the Artemis edge parses and prints them. */
final class ArtemisMessageIds {

    private ArtemisMessageIds() {}

    static List<Long> numbers(List<String> ids) {
        return ids.stream().map(ArtemisMessageIds::number).toList();
    }

    static List<String> texts(List<Long> ids) {
        return ids.stream().map(String::valueOf).toList();
    }

    static long number(String id) {
        try {
            return Long.parseLong(id.trim());
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException("'" + id + "' is not a message id of this broker.");
        }
    }
}
