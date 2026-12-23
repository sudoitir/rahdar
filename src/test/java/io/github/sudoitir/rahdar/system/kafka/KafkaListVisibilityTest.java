package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Hidden;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.DescribeAclsOptions;
import org.apache.kafka.clients.admin.DescribeAclsResult;
import org.apache.kafka.clients.admin.DescribeConsumerGroupsOptions;
import org.apache.kafka.clients.admin.DescribeConsumerGroupsResult;
import org.apache.kafka.clients.admin.DescribeTopicsOptions;
import org.apache.kafka.clients.admin.DescribeTopicsResult;
import org.apache.kafka.clients.admin.DescribeTransactionsOptions;
import org.apache.kafka.clients.admin.DescribeTransactionsResult;
import org.apache.kafka.clients.admin.GroupListing;
import org.apache.kafka.clients.admin.ListGroupsOptions;
import org.apache.kafka.clients.admin.ListGroupsResult;
import org.apache.kafka.clients.admin.ListTransactionsOptions;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.acl.AccessControlEntry;
import org.apache.kafka.common.acl.AclBinding;
import org.apache.kafka.common.acl.AclBindingFilter;
import org.apache.kafka.common.acl.AclOperation;
import org.apache.kafka.common.acl.AclPermissionType;
import org.apache.kafka.common.errors.ClusterAuthorizationException;
import org.apache.kafka.common.errors.GroupAuthorizationException;
import org.apache.kafka.common.errors.GroupIdNotFoundException;
import org.apache.kafka.common.errors.SecurityDisabledException;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.apache.kafka.common.errors.TransactionalIdAuthorizationException;
import org.apache.kafka.common.errors.TransactionalIdNotFoundException;
import org.apache.kafka.common.errors.UnknownServerException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.apache.kafka.common.resource.PatternType;
import org.apache.kafka.common.resource.ResourcePattern;
import org.apache.kafka.common.resource.ResourceType;
import org.junit.jupiter.api.Test;

/** What is asked to find out what Kafka leaves out of its lists, and what is said of each answer (ADR-0303). */
class KafkaListVisibilityTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String TOPICS = "Shows only the topics this account may see";
    private static final String GROUPS = "Shows only the groups this account may see";
    private static final String TRANSACTIONS = "Shows only the transactions this account may see";

    private final Admin admin = mock(Admin.class);
    private final ListVisibility visibility;

    /** The topics the account may describe that exist; every other name it may describe does not. */
    private final Set<String> existing = new HashSet<>();

    /** The prefixes the account is refused, by kind of name. */
    private final Set<String> refusedTopics = new HashSet<>();

    private boolean refusedGroups;
    private boolean refusedTransactions;
    private final List<String> askedTopics = new ArrayList<>();
    private int coordinatorQuestions;

    @SuppressWarnings("unchecked")
    KafkaListVisibilityTest() {
        BrokerGateway gateway = mock(BrokerGateway.class);
        ClusterConnection connection = mock(ClusterConnection.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        when(connection.unwrap(Admin.class)).thenReturn(Optional.of(admin));
        visibility = new KafkaListVisibility(new KafkaAdminReads(gateway));
        existing.addAll(List.of("__consumer_offsets", "__transaction_state"));
        acls(failed(new ClusterAuthorizationException("refused")));
        groupsListed(0);
        when(admin.describeTopics(anyCollection(), any(DescribeTopicsOptions.class)))
                .thenAnswer(call -> {
                    String name =
                            call.<Collection<String>>getArgument(0).iterator().next();
                    askedTopics.add(name);
                    DescribeTopicsResult result = mock(DescribeTopicsResult.class);
                    when(result.topicNameValues()).thenReturn(Map.of(name, topic(name)));
                    return result;
                });
        when(admin.describeConsumerGroups(anyCollection(), any(DescribeConsumerGroupsOptions.class)))
                .thenAnswer(call -> {
                    coordinatorQuestions++;
                    String name =
                            call.<Collection<String>>getArgument(0).iterator().next();
                    DescribeConsumerGroupsResult result = mock(DescribeConsumerGroupsResult.class);
                    KafkaFuture<ConsumerGroupDescription> answer = failed(
                            refusedGroups
                                    ? new GroupAuthorizationException("refused")
                                    : new GroupIdNotFoundException("none"));
                    when(result.describedGroups()).thenReturn(Map.of(name, answer));
                    return result;
                });
        when(admin.describeTransactions(anyCollection(), any(DescribeTransactionsOptions.class)))
                .thenAnswer(call -> {
                    coordinatorQuestions++;
                    DescribeTransactionsResult result = mock(DescribeTransactionsResult.class);
                    when(result.description(any()))
                            .thenReturn(failed(
                                    refusedTransactions
                                            ? new TransactionalIdAuthorizationException("refused")
                                            : new TransactionalIdNotFoundException("none")));
                    return result;
                });
    }

    private KafkaFuture<TopicDescription> topic(String name) {
        if (refusedTopics.stream().anyMatch(name::startsWith)) {
            return failed(new TopicAuthorizationException("refused"));
        }
        return existing.contains(name)
                ? KafkaFuture.completedFuture(new TopicDescription(name, false, List.of()))
                : failed(new UnknownTopicOrPartitionException("none"));
    }

    private static <T> KafkaFuture<T> failed(RuntimeException failure) {
        KafkaFutureImpl<T> future = new KafkaFutureImpl<>();
        future.completeExceptionally(failure);
        return future;
    }

    private void acls(KafkaFuture<Collection<AclBinding>> answer) {
        DescribeAclsResult result = mock(DescribeAclsResult.class);
        when(result.values()).thenReturn(answer);
        when(admin.describeAcls(any(AclBindingFilter.class), any(DescribeAclsOptions.class)))
                .thenReturn(result);
    }

    private static AclBinding acl(PatternType pattern, String topic, AclPermissionType how) {
        return new AclBinding(
                new ResourcePattern(ResourceType.TOPIC, topic, pattern),
                new AccessControlEntry("User:payments", "*", AclOperation.DESCRIBE, how));
    }

    private void groupsListed(int count) {
        ListGroupsResult result = mock(ListGroupsResult.class);
        when(result.all())
                .thenReturn(KafkaFuture.completedFuture(IntStream.range(0, count)
                        .mapToObj(i -> mock(GroupListing.class))
                        .toList()));
        when(admin.listGroups(any(ListGroupsOptions.class))).thenReturn(result);
    }

    private List<String> reasonsFor(String list) {
        return visibility.find(CLUSTER).hidden().stream()
                .filter(h -> h.lists().contains(list))
                .map(Hidden::gap)
                .map(ListGap::reason)
                .toList();
    }

    @Test
    void anAccountRefusedNamesNobodyUsesSeesOnlyWhatItWasGranted() {
        refusedTopics.addAll(List.of("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m"));
        refusedTopics.addAll(List.of("n", "o", "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z"));
        IntStream.range(0, 10).forEach(i -> refusedTopics.add(String.valueOf(i)));
        refusedGroups = true;
        refusedTransactions = true;

        assertThat(reasonsFor("DESTINATION")).containsExactly(TOPICS);
        assertThat(reasonsFor("SUBSCRIPTION")).containsExactly(TOPICS, GROUPS);
        assertThat(reasonsFor("kafka.group")).containsExactly(GROUPS);
        assertThat(reasonsFor("kafka.partition")).containsExactly(TOPICS);
        assertThat(reasonsFor("kafka.transactional-id")).containsExactly(TRANSACTIONS);
        assertThat(reasonsFor(ListVisibility.READERS))
                .singleElement()
                .asString()
                .contains("others may be affected");
        assertThat(visibility.find(CLUSTER).hidden()).allSatisfy(h -> {
            assertThat(h.gap().certain()).isFalse();
            assertThat(h.gap().snippet()).contains("--operation Describe");
        });
    }

    @Test
    void anAccountThatIsRefusedNothingIsNotWarned() {
        assertThat(visibility.find(CLUSTER).hidden()).isEmpty();
    }

    @Test
    void withoutAnAuthorizerNothingElseIsAsked() {
        acls(failed(new SecurityDisabledException("none")));

        assertThat(visibility.find(CLUSTER).hidden()).isEmpty();
        assertThat(askedTopics).isEmpty();
        assertThat(coordinatorQuestions).isZero();
    }

    /**
     * Kafka lists every group to an account that may describe the cluster, and refuses it those it may not describe, which
     * fails the read of the groups on topics. The groups page fails by itself.
     */
    @Test
    void anAccountThatIsListedEveryGroupButMayNotReadThemIsToldWhereTheyAreRead() {
        refusedGroups = true;
        for (KafkaFuture<Collection<AclBinding>> rules : List.<KafkaFuture<Collection<AclBinding>>>of(
                KafkaFuture.completedFuture(List.of()), failed(new UnknownServerException("not implemented")))) {
            acls(rules);

            assertThat(visibility.find(CLUSTER).hidden()).singleElement().satisfies(h -> {
                assertThat(h.lists()).containsExactly("SUBSCRIPTION");
                assertThat(h.gap().certain()).isFalse();
                assertThat(h.gap().reason()).contains("may not read every group");
                assertThat(h.gap().grant()).isEqualTo("Describe on every group");
                assertThat(h.gap().snippet()).endsWith("--group '*'");
            });
        }

        refusedGroups = false;
        assertThat(visibility.find(CLUSTER).hidden()).isEmpty();
    }

    /** Every group is listed to it, so an empty listing says that there is none, though the topic is hidden. */
    @Test
    void anAccountThatIsListedEveryGroupIsNotWarnedWhereThereIsNone() {
        refusedTopics.add("__consumer_offsets");
        refusedGroups = true;
        acls(KafkaFuture.completedFuture(List.of()));

        assertThat(visibility.find(CLUSTER).hidden()).isEmpty();
        verify(admin, never()).describeConsumerGroups(anyCollection(), any(DescribeConsumerGroupsOptions.class));
    }

    /** A coordinator asked about a name it may describe creates its topic, so a cluster without one is not asked. */
    @Test
    void aClusterThatNeverHadAGroupOrATransactionIsNotAskedAndNotWarnedAbout() {
        existing.clear();
        refusedGroups = true;
        refusedTransactions = true;

        assertThat(visibility.find(CLUSTER).hidden()).isEmpty();
        assertThat(coordinatorQuestions).isZero();
    }

    @Test
    void whereTheCoordinatorsTopicIsHiddenAListedNameShowsThatItExists() {
        refusedTopics.add("__");
        assertThat(reasonsFor("kafka.group")).containsExactly("There may be groups this account cannot see");
        assertThat(reasonsFor("kafka.transactional-id"))
                .containsExactly("There may be transactions this account cannot see");
        assertThat(visibility.find(CLUSTER).hidden())
                .extracting(h -> h.gap().snippet())
                .allSatisfy(
                        command -> assertThat(command).contains("--topic __").doesNotContain("*"));
        assertThat(coordinatorQuestions).isZero();

        groupsListed(1);
        assertThat(reasonsFor("kafka.group")).isEmpty();
        assertThat(reasonsFor("kafka.transactional-id"))
                .containsExactly("There may be transactions this account cannot see");
        // The broker would log a line for each id it leaves out.
        verify(admin, never()).listTransactions(any(ListTransactionsOptions.class));

        refusedGroups = true;
        assertThat(reasonsFor("kafka.group")).containsExactly(GROUPS);
    }

    @Test
    void aRuleThatHidesSomeTopicsIsNoticedAndNoCommandIsOffered() {
        refusedTopics.add("payments-");
        acls(KafkaFuture.completedFuture(List.of(acl(PatternType.PREFIXED, "payments-", AclPermissionType.DENY))));

        assertThat(visibility.find(CLUSTER).hidden()).singleElement().satisfies(h -> {
            assertThat(h.gap().reason()).isEqualTo(TOPICS);
            assertThat(h.gap().grant()).contains("own rules", "shut other accounts out");
            assertThat(h.gap().snippet()).isNull();
        });
    }

    @Test
    void onlyAFewNamesAreAskedAboutWithTheDenyingRulesFirstAndNoneAfterARefusal() {
        List<AclBinding> many = new ArrayList<>(IntStream.range(0, 500)
                .mapToObj(i -> acl(PatternType.LITERAL, "orders-" + i, AclPermissionType.ALLOW))
                .toList());
        many.add(acl(PatternType.LITERAL, "zz-secret", AclPermissionType.DENY));
        acls(KafkaFuture.completedFuture(many));

        assertThat(visibility.find(CLUSTER).hidden()).isEmpty();
        // The two more are the coordinators' topics' own.
        assertThat(askedTopics).hasSizeLessThanOrEqualTo(KafkaAdminReads.MAX_NAMES + 2);

        refusedTopics.addAll(List.of("zz-secret", "orders-"));
        askedTopics.clear();
        assertThat(reasonsFor("DESTINATION")).containsExactly(TOPICS);
        assertThat(askedTopics.stream().filter(n -> n.equals("zz-secret") || n.startsWith("orders-")))
                .containsExactly("zz-secret");
    }

    @Test
    void aClusterThatDoesNotAnswerIsAFailureNotAnAnswer() {
        acls(failed(new TimeoutException("no answer")));

        assertThatThrownBy(() -> visibility.find(CLUSTER)).isInstanceOf(BrokerConnectionException.class);
    }
}
