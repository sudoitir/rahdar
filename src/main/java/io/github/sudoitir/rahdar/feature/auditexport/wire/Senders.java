package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Makes senders. Nothing is connected before the first batch. */
@Component
@RequiredArgsConstructor
public class Senders {

    /** How long connecting, and each wait for an answer, may take. */
    static final Duration TIMEOUT = Duration.ofSeconds(15);

    /** How long one batch may take in all, however slowly a receiver answers. */
    public static final Duration BATCH_LIMIT = Duration.ofSeconds(30);

    private final DestinationAddresses addresses;
    private final Clock clock;

    public Sender syslog(String host, int port, int facility, String structuredDataId, String hostname, String caPem) {
        return new SyslogSender(host, port, facility, structuredDataId, hostname, connections(caPem), TIMEOUT);
    }

    public Sender webhook(URI url, String signingKey, String caPem) {
        return new WebhookSender(url, signingKey, connections(caPem), TIMEOUT, clock);
    }

    public Sender splunk(URI base, String token, String sourceType, String caPem) {
        return new SplunkHecSender(base, token, sourceType, connections(caPem), TIMEOUT);
    }

    public Sender elasticWithApiKey(URI base, String index, String apiKey, String caPem) {
        return new ElasticSender(base, index, ElasticSender.apiKey(apiKey), connections(caPem), TIMEOUT);
    }

    public Sender elasticWithPassword(URI base, String index, String username, String password, String caPem) {
        return new ElasticSender(base, index, ElasticSender.basic(username, password), connections(caPem), TIMEOUT);
    }

    private GuardedConnections connections(String caPem) {
        return new GuardedConnections(TlsTrust.context(caPem), addresses);
    }

    static URI below(URI base, String path) {
        String address = base.toString();
        int end = address.length();
        while (address.charAt(end - 1) == '/') {
            end--;
        }
        return URI.create(address.substring(0, end) + path);
    }

    /** Sends a batch and gives it up after {@link #BATCH_LIMIT}: no timeout of a socket bounds all of it. */
    public static void send(Sender sender, List<WireEvent> batch) throws SendException, InterruptedException {
        send(sender, batch, BATCH_LIMIT);
    }

    static void send(Sender sender, List<WireEvent> batch, Duration limit) throws SendException, InterruptedException {
        FutureTask<Void> sending = new FutureTask<>(() -> {
            sender.send(batch);
            return null;
        });
        Thread.ofVirtual().name("audit-destination-send").start(sending);
        try {
            sending.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException _) {
            sender.abort();
            throw SendException.timeout();
        } catch (InterruptedException e) {
            sender.abort();
            throw e;
        } catch (ExecutionException e) {
            switch (e.getCause()) {
                case SendException refused -> throw refused;
                case RuntimeException failed -> throw failed;
                case Error error -> throw error;
                default -> throw new IllegalStateException("A batch failed in a way no sender has", e.getCause());
            }
        }
    }
}
