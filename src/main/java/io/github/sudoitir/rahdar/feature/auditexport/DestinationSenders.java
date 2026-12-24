package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.feature.auditexport.wire.Sender;
import io.github.sudoitir.rahdar.feature.auditexport.wire.Senders;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Makes the sender of a destination. This is the only place where its secrets are opened to be used. */
@Component
@RequiredArgsConstructor
class DestinationSenders {

    private final DestinationStore store;
    private final Senders senders;

    /** @throws StalePreviewException when the destination was changed since it was read */
    Sender open(AuditDestination destination) {
        AuditDestinationSettings s = destination.settings();
        Map<String, String> secrets = store.secrets(destination);
        String path = secrets.get(AuditDestination.URL_PATH);
        return switch (destination.kind()) {
            case SYSLOG ->
                senders.syslog(
                        s.host(),
                        s.port(),
                        s.facilityOrDefault(),
                        s.structuredDataIdOrDefault(),
                        s.hostname(),
                        s.caPem());
            case WEBHOOK -> senders.webhook(s.address(path), secrets.get("signingKey"), s.caPem());
            case SPLUNK_HEC -> senders.splunk(s.address(path), secrets.get("token"), s.sourceType(), s.caPem());
            case ELASTIC ->
                secrets.containsKey("apiKey")
                        ? senders.elasticWithApiKey(s.address(path), s.index(), secrets.get("apiKey"), s.caPem())
                        : senders.elasticWithPassword(
                                s.address(path), s.index(), s.username(), secrets.get("password"), s.caPem());
        };
    }
}
