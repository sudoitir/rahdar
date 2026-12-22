package io.github.sudoitir.rahdar.feature.alerting;

import java.text.Normalizer;
import java.text.Normalizer.Form;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Keeps a stored text where a change asks for the same one in another Unicode form: the approval gate writes what it
 * holds normalised.
 */
final class Spelling {

    private Spelling() {}

    static String keep(String asked, String stored) {
        return asked != null && stored != null && normal(asked).equals(normal(stored)) ? stored : asked;
    }

    /** The same for each member of a JSON object. */
    static String keepJson(String asked, String stored, ObjectMapper json) {
        if (!(tree(asked, json) instanceof ObjectNode kept) || !(tree(stored, json) instanceof ObjectNode before)) {
            return asked;
        }
        boolean changed = false;
        for (String member : kept.propertyNames().stream().toList()) {
            JsonNode was = before.get(member);
            JsonNode is = kept.get(member);
            if (was != null && !was.equals(is) && normal(was.toString()).equals(normal(is.toString()))) {
                kept.set(member, was);
                changed = true;
            }
        }
        return changed ? kept.toString() : asked;
    }

    /** The JSON, or {@code null} when it is none: whoever stores it says so. */
    private static JsonNode tree(String text, ObjectMapper json) {
        try {
            return json.readTree(text);
        } catch (RuntimeException _) {
            return null;
        }
    }

    private static String normal(String text) {
        return Normalizer.normalize(text, Form.NFC);
    }
}
