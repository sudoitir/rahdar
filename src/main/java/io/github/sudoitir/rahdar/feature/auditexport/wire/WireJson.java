package io.github.sudoitir.rahdar.feature.auditexport.wire;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Quotes text and reads answers. The mapper is fixed, so the messages do not follow the application's JSON settings. */
final class WireJson {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private WireJson() {}

    static String quote(String text) {
        return MAPPER.writeValueAsString(text);
    }

    /** The answer; a missing node when it is not JSON. */
    static JsonNode parse(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (JacksonException _) {
            return MAPPER.missingNode();
        }
    }
}
