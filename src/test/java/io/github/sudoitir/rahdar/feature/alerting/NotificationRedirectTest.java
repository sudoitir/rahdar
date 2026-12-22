package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import tools.jackson.databind.json.JsonMapper;

/** A receiver that answers with a redirect: the policy checked its address, not the one it points to. */
class NotificationRedirectTest {

    private final List<String> elsewhere = new CopyOnWriteArrayList<>();
    private HttpServer receiver;
    private HttpServer other;
    private volatile int answer = 200;
    private WebhookSender sender;

    @BeforeEach
    void start() throws IOException {
        other = server();
        other.createContext("/", exchange -> {
            elsewhere.add(exchange.getRequestMethod() + " "
                    + exchange.getRequestBody().readAllBytes().length);
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        receiver = server();
        receiver.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Location", url(other));
            exchange.sendResponseHeaders(answer, -1);
            exchange.close();
        });
        AlertingProperties properties = Mockito.mock(AlertingProperties.class);
        Mockito.when(properties.connectTimeout()).thenReturn(Duration.ofSeconds(5));
        sender = new WebhookSender(
                new NotificationHttpConfig().notificationRestClient(properties),
                JsonMapper.builder().build());
    }

    @AfterEach
    void stop() {
        receiver.stop(0);
        other.stop(0);
    }

    private static HttpServer server() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
        return server;
    }

    private static String url(HttpServer server) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    private NotificationSender.Result send() {
        return sender.send(1, "{\"url\":\"" + url(receiver) + "\"}", "c2VjcmV0", "{\"alert\":\"disk\"}");
    }

    @ParameterizedTest
    @ValueSource(ints = {301, 302, 303, 307, 308})
    void aRedirectIsNotFollowedAndIsNotADelivery(int status) {
        answer = status;

        NotificationSender.Result result = send();

        assertThat(elsewhere).as("requests that reached the redirect's target").isEmpty();
        assertThat(result.success()).isFalse();
        assertThat(result.error()).contains(String.valueOf(status));
    }

    @Test
    void anOrdinaryAnswerIsADelivery() {
        assertThat(send().success()).isTrue();
    }
}
