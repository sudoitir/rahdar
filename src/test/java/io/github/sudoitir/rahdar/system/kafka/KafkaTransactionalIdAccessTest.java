package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.kafka.KafkaAdminReads.TransactionSight;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.HangingVerdict;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.DescribeAclsOptions;
import org.apache.kafka.clients.admin.DescribeAclsResult;
import org.apache.kafka.clients.admin.DescribeTopicsOptions;
import org.apache.kafka.clients.admin.DescribeTopicsResult;
import org.apache.kafka.clients.admin.DescribeTransactionsOptions;
import org.apache.kafka.clients.admin.DescribeTransactionsResult;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.acl.AccessControlEntry;
import org.apache.kafka.common.acl.AclBinding;
import org.apache.kafka.common.acl.AclBindingFilter;
import org.apache.kafka.common.acl.AclOperation;
import org.apache.kafka.common.acl.AclPermissionType;
import org.apache.kafka.common.errors.ClusterAuthorizationException;
import org.apache.kafka.common.errors.SecurityDisabledException;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.apache.kafka.common.errors.TransactionalIdAuthorizationException;
import org.apache.kafka.common.errors.TransactionalIdNotFoundException;
import org.apache.kafka.common.errors.UnknownServerException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.errors.UnsupportedVersionException;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.apache.kafka.common.resource.PatternType;
import org.apache.kafka.common.resource.ResourcePattern;
import org.apache.kafka.common.resource.ResourceType;
import org.junit.jupiter.api.Test;

/** Only the broker's own answers say what the account sees: every kind of id is asked about, and no failure is a yes. */
class KafkaTransactionalIdAccessTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final Node BROKER = new Node(1, "broker", 9092);
    private static final RuntimeException NOBODY_USES_IT = new TransactionalIdNotFoundException("none");
    private static final RuntimeException REFUSED = new TransactionalIdAuthorizationException("refused");

    private final Admin admin = mock(Admin.class);
    private final List<List<String>> asked = new ArrayList<>();
    private final KafkaAdminReads reads;

    KafkaTransactionalIdAccessTest() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.unwrap(Admin.class)).thenReturn(Optional.of(admin));
        reads = new KafkaAdminReads(gateway);
        coordinator(KafkaFuture.completedFuture(topic(BROKER, BROKER)));
        acls(KafkaFuture.completedFuture(List.of()));
        ids(id -> NOBODY_USES_IT);
    }

    private static <T> KafkaFuture<T> failed(RuntimeException failure) {
        KafkaFutureImpl<T> future = new KafkaFutureImpl<>();
        future.completeExceptionally(failure);
        return future;
    }

    private static TopicDescription topic(Node... leaders) {
        return new TopicDescription(
                "__transaction_state",
                true,
                IntStream.range(0, leaders.length)
                        .mapToObj(i -> new TopicPartitionInfo(i, leaders[i], List.of(BROKER), List.of(BROKER)))
                        .toList());
    }

    private void coordinator(KafkaFuture<TopicDescription> answer) {
        DescribeTopicsResult result = mock(DescribeTopicsResult.class);
        when(result.topicNameValues()).thenReturn(Map.of("__transaction_state", answer));
        when(admin.describeTopics(anyCollection(), any(DescribeTopicsOptions.class)))
                .thenReturn(result);
    }

    private void acls(KafkaFuture<Collection<AclBinding>> answer) {
        DescribeAclsResult result = mock(DescribeAclsResult.class);
        when(result.values()).thenReturn(answer);
        when(admin.describeAcls(any(AclBindingFilter.class), any(DescribeAclsOptions.class)))
                .thenReturn(result);
    }

    private static AclBinding acl(PatternType type, String name) {
        return new AclBinding(
                new ResourcePattern(ResourceType.TRANSACTIONAL_ID, name, type),
                new AccessControlEntry("User:payments", "*", AclOperation.WRITE, AclPermissionType.ALLOW));
    }

    private void ids(Function<String, RuntimeException> answers) {
        when(admin.describeTransactions(anyCollection(), any(DescribeTransactionsOptions.class)))
                .thenAnswer(call -> {
                    asked.add(List.copyOf(call.<Collection<String>>getArgument(0)));
                    DescribeTransactionsResult result = mock(DescribeTransactionsResult.class);
                    when(result.description(any())).thenAnswer(id -> failed(answers.apply(id.getArgument(0))));
                    return result;
                });
    }

    private void assertSight(HangingVerdict verdict, String... reason) {
        TransactionSight sight = reads.transactionSight(CLUSTER);
        assertThat(sight.verdict()).isEqualTo(verdict);
        if (reason.length == 0) {
            assertThat(sight.reason()).isNull();
        } else {
            assertThat(sight.reason()).contains(reason);
        }
    }

    @Test
    void anAccountThatIsRefusedNoIdSeesEveryTransaction() {
        acls(KafkaFuture.completedFuture(List.of(
                acl(PatternType.LITERAL, "*"),
                acl(PatternType.LITERAL, "payments-tx"),
                acl(PatternType.LITERAL, "payments-tx"),
                acl(PatternType.PREFIXED, "billing-"))));

        assertSight(HangingVerdict.HANGING);

        assertThat(asked)
                .singleElement()
                .satisfies(ids -> assertThat(ids)
                        .hasSize(4)
                        .contains("payments-tx", "billing-")
                        .doesNotContain("*")
                        .anyMatch(id -> id.startsWith("billing-") && id.length() > 30));
    }

    @Test
    void oneRefusalAmongManyMeansATransactionMayBeHidden() {
        acls(KafkaFuture.completedFuture(IntStream.range(0, 1200)
                .mapToObj(i -> acl(PatternType.LITERAL, "tx-" + i))
                .toList()));
        ids(id -> id.equals("tx-1199") ? REFUSED : NOBODY_USES_IT);

        assertSight(HangingVerdict.MAY_BE_RUNNING, "Describe on every transactional id");

        assertThat(asked)
                .allSatisfy(ids -> assertThat(ids).hasSizeLessThanOrEqualTo(KafkaAdminReads.QUESTIONS_AT_ONCE));
        assertThat(asked.stream().flatMap(List::stream)).contains("tx-1199");
    }

    @Test
    void aRefusalOfTheUnusedIdIsEnoughWhereTheAclsCannotBeRead() {
        acls(failed(new ClusterAuthorizationException("refused")));
        ids(id -> REFUSED);

        assertSight(HangingVerdict.MAY_BE_RUNNING, "Describe on every transactional id");
    }

    @Test
    void aclsTheAccountMayNotReadLeaveItUnknown() {
        acls(failed(new ClusterAuthorizationException("refused")));

        assertSight(HangingVerdict.NOT_CHECKED, "may not read the ACLs", "Describe on the cluster");
    }

    /** An authorizer that keeps its rules elsewhere fails to list them, for a super user too, however often one asks. */
    @Test
    void anAuthorizerThatListsNoRulesLeavesItUnknownForGood() {
        acls(failed(new UnknownServerException("not implemented")));

        assertSight(HangingVerdict.NOT_CHECKED, "does not list its rules", "kafka-transactions.sh as a super user");
        assertThat(asked).singleElement().satisfies(ids -> assertThat(ids).hasSize(1));

        ids(id -> REFUSED);
        assertSight(HangingVerdict.MAY_BE_RUNNING, "Describe on every transactional id");
    }

    @Test
    void withoutAnAuthorizerNobodyIsRefused() {
        acls(failed(new SecurityDisabledException("no authorizer")));

        assertSight(HangingVerdict.HANGING);
        assertThat(asked).singleElement().satisfies(ids -> assertThat(ids).hasSize(1));
    }

    @Test
    void moreAclsThanAreAskedAboutAreSaidToBeUnchecked() {
        acls(KafkaFuture.completedFuture(IntStream.range(0, KafkaAdminReads.MAX_QUESTIONS)
                .mapToObj(i -> acl(PatternType.LITERAL, "tx-" + i))
                .toList()));

        assertSight(HangingVerdict.NOT_CHECKED, "too many ACLs");
        assertThat(asked).singleElement().satisfies(ids -> assertThat(ids).hasSize(1));
    }

    @Test
    void aCoordinatorPartitionWithoutALeaderHidesItsTransactions() {
        coordinator(KafkaFuture.completedFuture(topic(BROKER, null)));
        assertSight(HangingVerdict.NOT_CHECKED, "no leader");

        coordinator(KafkaFuture.completedFuture(topic(Node.noNode(), BROKER)));
        assertSight(HangingVerdict.NOT_CHECKED, "no leader");
    }

    @Test
    void aCoordinatorTopicThatIsMissingOrRefusedLeavesItUnknown() {
        coordinator(failed(new UnknownTopicOrPartitionException("none")));
        assertSight(HangingVerdict.NOT_CHECKED, "no __transaction_state topic");

        coordinator(failed(new TopicAuthorizationException("refused")));
        assertSight(HangingVerdict.NOT_CHECKED, "Grant it Describe on that topic");
    }

    @Test
    void aClusterThatDoesNotAnswerIsAFailureNotAnAnswer() {
        ids(id -> new TimeoutException("no answer"));
        assertThatThrownBy(() -> reads.transactionSight(CLUSTER)).isInstanceOf(BrokerConnectionException.class);

        acls(failed(new TimeoutException("no answer")));
        assertThatThrownBy(() -> reads.transactionSight(CLUSTER)).isInstanceOf(BrokerConnectionException.class);

        coordinator(failed(new TimeoutException("no answer")));
        assertThatThrownBy(() -> reads.transactionSight(CLUSTER)).isInstanceOf(BrokerConnectionException.class);
    }

    @Test
    void aReleaseThatCannotAnswerIsAFailureNotAnAnswer() {
        ids(id -> new UnsupportedVersionException("too old"));

        assertThatThrownBy(() -> reads.transactionSight(CLUSTER)).isInstanceOf(ConflictException.class);
    }
}
