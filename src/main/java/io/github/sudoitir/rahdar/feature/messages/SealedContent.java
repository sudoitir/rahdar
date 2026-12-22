package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.SendMessageRequest;
import io.github.sudoitir.rahdar.kernel.gate.PackedText;
import java.util.Map;
import tools.jackson.databind.json.JsonMapper;

/**
 * The content of a message to send, as one text of an operation's parameters, which is redacted whole. Apart from
 * hiding it in one place, this keeps it exact: the parameters' own form drops an empty property and refuses a fraction.
 */
record SealedContent(String body, Map<String, Object> headers, Map<String, Object> properties) {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static String of(SendMessageRequest request) {
        return PackedText.pack(
                JSON.writeValueAsString(new SealedContent(request.body(), request.headers(), request.properties())));
    }

    static SealedContent read(String sealed) {
        return JSON.readValue(PackedText.unpack(sealed), SealedContent.class);
    }

    /** The content is never printed. */
    @Override
    public String toString() {
        return "SealedContent[" + body.length() + " characters]";
    }
}
