package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * Posts a batch to Splunk's HTTP Event Collector, one event for each entry, with a line break between them. It was delivered
 * when the collector answers 2xx with {@code "code":0}, or with one of the two codes that add a warning to a success.
 */
public final class SplunkHecSender implements Sender {

    /** Success, and taken although the queue (24) or the one of acknowledgments (25) is nearly full. */
    private static final Set<Integer> TAKEN = Set.of(0, 24, 25);

    /**
     * Invalid data format, event field required, blank, and an error in indexed fields. The collector also answers 400 for a
     * wrong index, a token that is disabled and a channel that is missing.
     */
    private static final Set<Integer> CONTENT = Set.of(6, 12, 13, 15);

    private static final int BAD_REQUEST = 400;
    private static final int TOO_LARGE = 413;

    private final String token;
    private final String sourceType;
    private final HttpPost http;

    /** @param base the collector's address without a path, or with the one of a proxy in front of it */
    SplunkHecSender(URI base, String token, String sourceType, GuardedConnections connections, Duration timeout) {
        this.token = token;
        this.sourceType = sourceType;
        this.http = new HttpPost(Senders.below(base, "/services/collector/event"), connections, timeout);
    }

    @Override
    public void send(List<WireEvent> batch) throws SendException {
        String body = batch.stream().map(this::line).collect(Collectors.joining("\n"));
        int code = code(http.post(
                "application/json",
                Map.of("Authorization", "Splunk " + token),
                body,
                (status, answer) ->
                        status == TOO_LARGE || status == BAD_REQUEST && CONTENT.contains(code(answer.get()))));
        if (!TAKEN.contains(code)) {
            String message = "The collector did not accept the events.";
            throw CONTENT.contains(code) ? SendException.contentRefused(message) : SendException.refused(message);
        }
    }

    /** The number the collector gives its answer; -1 when there is none. */
    private static int code(String answer) {
        JsonNode code = WireJson.parse(answer).path("code");
        return code.isIntegralNumber() ? code.asInt() : -1;
    }

    private String line(WireEvent event) {
        long millis = event.ts().toEpochMilli();
        return "{\"time\":" + millis / 1000 + "." + String.format(Locale.ROOT, "%03d", millis % 1000)
                + ",\"sourcetype\":" + WireJson.quote(sourceType) + ",\"source\":\"rahdar\",\"event\":" + event.json()
                + "}";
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
        return "SplunkHecSender[" + http.host() + "]";
    }
}
