package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;

/**
 * Posts a batch to Splunk's HTTP Event Collector, one event for each entry, with a line break between them. It was delivered
 * when the collector answers 2xx with {@code "code":0}.
 */
public final class SplunkHecSender implements Sender {

    private final String token;
    private final HttpPost http;

    /** @param base the collector's address without a path, or with the one of a proxy in front of it */
    SplunkHecSender(URI base, String token, GuardedConnections connections, Duration timeout) {
        this.token = token;
        this.http = new HttpPost(Senders.below(base, "/services/collector/event"), connections, timeout);
    }

    @Override
    public void send(List<WireEvent> batch) throws SendException {
        String body = batch.stream().map(SplunkHecSender::line).collect(Collectors.joining("\n"));
        JsonNode code = WireJson.parse(
                        http.post("application/json", Map.of("Authorization", "Splunk " + token), body))
                .path("code");
        if (!code.isIntegralNumber() || code.asInt() != 0) {
            throw SendException.refused("The collector did not accept the events.");
        }
    }

    private static String line(WireEvent event) {
        long millis = event.ts().toEpochMilli();
        return "{\"time\":" + millis / 1000 + "." + String.format(Locale.ROOT, "%03d", millis % 1000)
                + ",\"sourcetype\":\"artemis:audit\",\"source\":\"rahdar\",\"event\":" + event.json() + "}";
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
