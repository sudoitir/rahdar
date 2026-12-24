package io.github.sudoitir.rahdar.system.rabbitmq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.CreationRulesFixture;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.ExchangeCreate;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqChanges.QueueCreate;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqOps.Verb;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqPublishedOperations.ExchangeCreateInput;
import io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqPublishedOperations.QueueCreateInput;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A RabbitMQ create run by its type pins what its preview saw, after the permission was checked. */
class RabbitMqPublishedOperationsTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final RabbitMqOps ops = mock(RabbitMqOps.class);
    private final RabbitMqChanges changes = mock(RabbitMqChanges.class);
    private final ClusterFeatureGuard guard = mock(ClusterFeatureGuard.class);
    private final RabbitMqPublishedOperations published = new RabbitMqPublishedOperations();

    @Test
    void aCreatePinsTheStateItsPreviewSaw() {
        when(ops.preview(eq(CLUSTER), any(), eq(Verb.CREATE), any()))
                .thenReturn(RabbitMqFixtures.preview(RabbitMqFixtures.ETAG, 0));

        QueueCreate queue = published
                .publishedRabbitMqQueueCreate(
                        new RabbitMqQueues(access, ops, changes, CreationRulesFixture.none()), guard)
                .resolve(new QueueCreateInput(
                        CLUSTER, "/", "q", "quorum", null, null, null, Map.of("x-delivery-limit", 5L)));
        ExchangeCreate exchange = published
                .publishedRabbitMqExchangeCreate(
                        new RabbitMqExchanges(access, ops, changes, CreationRulesFixture.none()), guard)
                .resolve(new ExchangeCreateInput(CLUSTER, "/", "events", "topic", null, null, null, null));

        assertThat(queue.etag()).isEqualTo(RabbitMqFixtures.ETAG);
        assertThat(queue.attributes()).containsEntry(RabbitMqIds.ARGUMENT_PREFIX + "x-delivery-limit", 5L);
        assertThat(exchange.etag()).isEqualTo(RabbitMqFixtures.ETAG);
    }

    @Test
    void aCallerWithoutThePermissionLearnsNothingOfTheCluster() {
        doThrow(new NotFoundException("cluster", CLUSTER)).when(access).requireCluster(any(), any());
        var create = published.publishedRabbitMqQueueCreate(
                new RabbitMqQueues(access, ops, changes, CreationRulesFixture.none()), guard);
        var input = new QueueCreateInput(CLUSTER, "/", "q", "quorum", null, null, null, null);

        assertThatThrownBy(() -> create.resolve(input)).isInstanceOf(NotFoundException.class);

        verify(access).requireCluster(any(), any());
        verifyNoInteractions(ops, guard);
    }
}
