package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.kafka.connect.ConnectCatalog;
import io.github.sudoitir.openbroker.kafka.connect.Connector;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorState;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorType;
import io.github.sudoitir.openbroker.kafka.connect.Connectors;
import io.github.sudoitir.rahdar.platform.broker.FlowSampler.FlowMember;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class KafkaConnectWritersTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-24T12:00:00Z");

    private final KafkaConnectors connectors = mock(KafkaConnectors.class);
    private final KafkaConnectionRepository connections = mock(KafkaConnectionRepository.class);
    private final ConnectCatalog catalog = mock(ConnectCatalog.class);
    private final Clock clock = mock(Clock.class);
    private final KafkaConnectWriters writers = new KafkaConnectWriters(connectors, connections, clock);

    @BeforeEach
    void cluster() {
        endpoint("http://connect:8083");
        when(clock.instant()).thenReturn(NOW);
        when(connectors.call(eq(CLUSTER), any()))
                .thenAnswer(call -> ((Function<ConnectCatalog, ?>) call.getArgument(1)).apply(catalog));
    }

    @Test
    void aRunningSourceConnectorWritesToEachOfItsTopics() {
        holds(
                connector("db", ConnectorType.SOURCE, ConnectorState.RUNNING, "orders", "payments"),
                connector("paused", ConnectorType.SOURCE, ConnectorState.PAUSED, "orders"),
                connector("lake", ConnectorType.SINK, ConnectorState.RUNNING, "orders"));

        writers.refresh(CLUSTER);

        assertThat(writers.of(CLUSTER))
                .extracting(FlowMember::clientId, FlowMember::destination, FlowMember::subscription)
                .containsExactly(tuple("connect-db", "orders", null), tuple("connect-db", "payments", null));
        verify(catalog, never()).connector("lake");
    }

    @Test
    void aSampleDoesNotWaitForConnect() throws InterruptedException {
        CountDownLatch answer = new CountDownLatch(1);
        when(catalog.connectors(anyInt())).thenAnswer(call -> {
            answer.await();
            return new Connectors(List.of(), 0);
        });

        assertThat(writers.of(CLUSTER)).isEmpty();
        assertThat(writers.of(CLUSTER)).isEmpty();
        verify(connectors, timeout(5000).times(1)).call(eq(CLUSTER), any());
        answer.countDown();
    }

    @Test
    void whatConnectSaidCountsForAWhileAfterItFallsSilent() {
        holds(connector("db", ConnectorType.SOURCE, ConnectorState.RUNNING, "orders"));
        writers.refresh(CLUSTER);
        when(catalog.connectors(anyInt())).thenThrow(new IllegalStateException("down"));

        when(clock.instant()).thenReturn(NOW.plus(Duration.ofMinutes(4)));
        writers.refresh(CLUSTER);
        assertThat(writers.of(CLUSTER)).extracting(FlowMember::clientId).containsExactly("connect-db");

        when(clock.instant()).thenReturn(NOW.plus(KafkaConnectWriters.SILENT).plusSeconds(1));
        assertThat(writers.of(CLUSTER)).isEmpty();
    }

    @Test
    void aClusterWithoutConnectIsNotAsked() {
        endpoint(null);

        assertThat(writers.of(CLUSTER)).isEmpty();
        verify(connectors, never()).call(any(), any());
    }

    private void endpoint(String url) {
        KafkaConnectionEntity connection = mock(KafkaConnectionEntity.class);
        when(connection.getConnectUrl()).thenReturn(url);
        when(connections.findById(CLUSTER)).thenReturn(Optional.of(connection));
    }

    private void holds(Connector... found) {
        when(catalog.connectors(anyInt())).thenReturn(new Connectors(List.of(found), found.length));
        for (Connector c : found) {
            when(catalog.connector(c.name())).thenReturn(c);
        }
    }

    private static Connector connector(String name, ConnectorType type, ConnectorState state, String... topics) {
        return new Connector(
                name,
                type,
                "x",
                state,
                "w:1",
                Optional.empty(),
                List.of(),
                Map.of(),
                List.of(topics),
                Optional.empty(),
                "e");
    }
}
