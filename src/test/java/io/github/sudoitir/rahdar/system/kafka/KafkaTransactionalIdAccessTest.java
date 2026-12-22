package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.DescribeTransactionsOptions;
import org.apache.kafka.clients.admin.DescribeTransactionsResult;
import org.apache.kafka.clients.admin.TransactionDescription;
import org.apache.kafka.common.errors.ClusterAuthorizationException;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.errors.TransactionalIdAuthorizationException;
import org.apache.kafka.common.errors.TransactionalIdNotFoundException;
import org.apache.kafka.common.errors.UnsupportedVersionException;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.junit.jupiter.api.Test;

/** Only the broker's own answer about a transactional id says what the account sees; no other failure does. */
class KafkaTransactionalIdAccessTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final KafkaFutureImpl<TransactionDescription> answer = new KafkaFutureImpl<>();
    private final KafkaAdminReads reads;

    KafkaTransactionalIdAccessTest() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        Admin admin = mock(Admin.class);
        DescribeTransactionsResult result = mock(DescribeTransactionsResult.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.unwrap(Admin.class)).thenReturn(Optional.of(admin));
        when(admin.describeTransactions(
                        eq(List.of(KafkaAdminReads.UNUSED_TRANSACTIONAL_ID)), any(DescribeTransactionsOptions.class)))
                .thenReturn(result);
        when(result.description(KafkaAdminReads.UNUSED_TRANSACTIONAL_ID)).thenReturn(answer);
        reads = new KafkaAdminReads(gateway);
    }

    @Test
    void anIdNobodyUsesIsNotFoundByAnAccountThatSeesThemAll() {
        answer.completeExceptionally(new TransactionalIdNotFoundException("none"));

        assertThat(reads.seesEveryTransactionalId(CLUSTER)).isTrue();
    }

    @Test
    void aRefusalOfTheIdMeansOthersMayBeHidden() {
        answer.completeExceptionally(new TransactionalIdAuthorizationException("refused"));

        assertThat(reads.seesEveryTransactionalId(CLUSTER)).isFalse();
    }

    @Test
    void aClusterThatDoesNotAnswerIsAFailureNotAnAnswer() {
        answer.completeExceptionally(new TimeoutException("no answer"));

        assertThatThrownBy(() -> reads.seesEveryTransactionalId(CLUSTER)).isInstanceOf(BrokerConnectionException.class);
    }

    @Test
    void anotherRefusalIsAFailureNotAnAnswer() {
        answer.completeExceptionally(new ClusterAuthorizationException("refused"));

        assertThatThrownBy(() -> reads.seesEveryTransactionalId(CLUSTER)).isInstanceOf(BrokerConnectionException.class);
    }

    @Test
    void aReleaseThatCannotAnswerIsAFailureNotAnAnswer() {
        answer.completeExceptionally(new UnsupportedVersionException("too old"));

        assertThatThrownBy(() -> reads.seesEveryTransactionalId(CLUSTER)).isInstanceOf(ConflictException.class);
    }
}
