package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Posts a batch to the bulk API of Elasticsearch, one {@code create} for each entry, with the entry's number and hash as
 * the document's id. So one that is sent again is not stored twice: 201 (created) and 409 (there already) both mean it was
 * delivered. A different entry never has the same id.
 */
public final class ElasticSender implements Sender {

    private static final int CREATED = 201;
    private static final int THERE_ALREADY = 409;
    private static final int TOO_LARGE = 413;

    /** Errors of an entry that have the status 400 and are not about the entry. */
    private static final Set<String> OF_THE_INDEX =
            Set.of("invalid_index_name_exception", "index_closed_exception", "validation_exception");

    private final String index;
    private final String authorization;
    private final HttpPost http;

    ElasticSender(URI base, String index, String authorization, GuardedConnections connections, Duration timeout) {
        this.index = index;
        this.authorization = authorization;
        this.http = new HttpPost(Senders.below(base, "/_bulk"), connections, timeout);
    }

    static String apiKey(String key) {
        return "ApiKey " + key;
    }

    static String basic(String username, String password) {
        return "Basic "
                + Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void send(List<WireEvent> batch) throws SendException {
        StringBuilder body = new StringBuilder();
        for (WireEvent event : batch) {
            body.append("{\"create\":{\"_index\":")
                    .append(WireJson.quote(index))
                    .append(",\"_id\":\"")
                    .append(event.id())
                    .append("\"}}\n");
            // A data stream needs the time under this name, so it goes in front of the entry's own fields.
            body.append("{\"@timestamp\":")
                    .append(WireJson.quote(event.ts().toString()))
                    .append(',')
                    .append(event.json(), 1, event.json().length())
                    .append('\n');
        }
        JsonNode answer = WireJson.parse(http.post(
                "application/x-ndjson",
                Map.of("Authorization", authorization),
                body.toString(),
                (status, _) -> status == TOO_LARGE));
        if (!answer.path("items").isArray()) {
            throw SendException.refused("The answer is not one of the bulk API.");
        }
        if (!answer.path("errors").asBoolean(false)) {
            return;
        }
        for (JsonNode item : answer.path("items")) {
            int status = item.path("create").path("status").asInt(0);
            if (status != CREATED && status != THERE_ALREADY) {
                String message = "An entry was refused with status " + status + ".";
                String error = item.path("create").path("error").path("type").asString("");
                throw HttpPost.isOnContent(status) && !OF_THE_INDEX.contains(error)
                        ? SendException.contentRefused(message)
                        : SendException.refused(message);
            }
        }
    }

    @Override
    public void abort() {
        http.abort();
    }

    @Override
    public void close() {
        // Each request ends its own connection.
    }

    @Override
    public String toString() {
        return "ElasticSender[" + http.host() + "]";
    }
}
