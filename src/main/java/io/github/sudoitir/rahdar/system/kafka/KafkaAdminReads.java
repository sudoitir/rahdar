package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.admin.KafkaErrors;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.SystemExtension;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigSource;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.GroupMember;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.HangingVerdict;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.AlterConfigsOptions;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.ConfigEntry.ConfigSynonym;
import org.apache.kafka.clients.admin.DescribeAclsOptions;
import org.apache.kafka.clients.admin.DescribeTopicsOptions;
import org.apache.kafka.clients.admin.DescribeTransactionsOptions;
import org.apache.kafka.clients.admin.DescribeTransactionsResult;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.clients.admin.ShareMemberDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.acl.AccessControlEntryFilter;
import org.apache.kafka.common.acl.AclBindingFilter;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.SecurityDisabledException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.apache.kafka.common.errors.TransactionalIdAuthorizationException;
import org.apache.kafka.common.errors.TransactionalIdNotFoundException;
import org.apache.kafka.common.errors.UnknownServerException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.errors.UnsupportedVersionException;
import org.apache.kafka.common.resource.PatternType;
import org.apache.kafka.common.resource.ResourcePatternFilter;
import org.apache.kafka.common.resource.ResourceType;
import org.springframework.stereotype.Component;

/**
 * What the broker SDK's neutral model does not carry, read from the connection's own admin client (ADR-0208): a group
 * member's partitions, a setting's source, default and sensitivity, and the broker's validation of a change. The
 * client belongs to the connection; it is never closed here. This is the one class that names a Kafka client type.
 */
@Component
@RequiredArgsConstructor
class KafkaAdminReads implements SystemExtension {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** How long one question about what the account sees may take. */
    private static final int QUESTION_MS = 10_000;

    /** The transactional ids asked about in one request. */
    static final int QUESTIONS_AT_ONCE = 500;

    /** The most ids asked about before a search or an abort; a cluster with more ACLs is not checked, and says so. */
    static final int MAX_QUESTIONS = 10_000;

    private static final String TRANSACTION_STATE = "__transaction_state";

    private static final String IDS_REFUSED = "The cluster's account may not describe every transactional id. Grant it"
            + " Describe on every transactional id (TransactionalId *), remove any rule that denies it some, then find"
            + " again.";
    private static final String ACLS_REFUSED = "The cluster's account may not read the ACLs, so it is unknown whether"
            + " it sees every transaction. Grant it Describe on the cluster, then find again.";
    private static final String ACLS_NOT_LISTED = "The cluster's authorizer does not list its rules, so it is unknown"
            + " whether its account sees every transaction. Check it with kafka-transactions.sh as a super user.";
    private static final String TOO_MANY_ACLS = "The cluster has too many ACLs on transactional ids to check whether"
            + " its account sees every transaction. Check it with kafka-transactions.sh as a super user.";
    private static final String NO_LEADER = "A partition of " + TRANSACTION_STATE + " has no leader, so the running"
            + " transactions on it are not listed. Find again when it has one.";
    private static final String NO_STATE_TOPIC = "The cluster has no " + TRANSACTION_STATE + " topic, so it cannot"
            + " say which transactions are running. Find again when a transactional producer has started.";
    private static final String STATE_TOPIC_REFUSED = "The cluster's account may not describe " + TRANSACTION_STATE
            + ", so it is unknown whether every running transaction is listed. Grant it Describe on that topic, then"
            + " find again.";

    /** What the account can tell of the transactions found: the verdict, and why it is not known that they hang. */
    record TransactionSight(HangingVerdict verdict, String reason) {}

    /** One setting as the broker describes it. */
    record Setting(
            String name, String value, ConfigSource source, String defaultValue, boolean readOnly, boolean sensitive) {}

    private final BrokerGateway gateway;

    @Override
    public String system() {
        return KafkaModule.SYSTEM;
    }

    /** The running members of a group and the partitions each holds. */
    List<GroupMember> members(UUID clusterId, String group, boolean share) {
        Admin admin = admin(clusterId);
        List<GroupMember> out = new ArrayList<>();
        if (share) {
            await(admin.describeShareGroups(List.of(group)).describedGroups().get(group))
                    .members()
                    .forEach(m -> out.add(member(m)));
        } else {
            await(admin.describeConsumerGroups(List.of(group)).describedGroups().get(group))
                    .members()
                    .forEach(m -> out.add(member(m)));
        }
        return out;
    }

    /** A topic's settings, each with where its value comes from. */
    List<Setting> settings(UUID clusterId, String topic) {
        ConfigResource resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
        Config config = await(admin(clusterId)
                .describeConfigs(
                        List.of(resource),
                        new org.apache.kafka.clients.admin.DescribeConfigsOptions().includeSynonyms(true))
                .values()
                .get(resource));
        return config.entries().stream().map(KafkaAdminReads::setting).toList();
    }

    /** The broker's refusal of one change, or empty when it would accept it. Nothing is applied. */
    Optional<String> validate(UUID clusterId, String topic, AlterConfigOp op) {
        ConfigResource resource = new ConfigResource(ConfigResource.Type.TOPIC, topic);
        try {
            await(admin(clusterId)
                    .incrementalAlterConfigs(
                            Map.of(resource, (Collection<AlterConfigOp>) List.of(op)),
                            new AlterConfigsOptions().validateOnly(true))
                    .values()
                    .get(resource));
            return Optional.empty();
        } catch (IllegalArgumentException e) {
            return Optional.of(e.getMessage());
        }
    }

    /**
     * Whether the account sees every running transaction. Kafka leaves out of its list, without saying so, the
     * transactions the account may not describe and those of a coordinator partition that no broker leads.
     *
     * <p>What the account may describe is asked, not computed: one transactional id for each set of ACL patterns that
     * can match one ({@link KafkaAclRegions}). That covers a rule that denies some ids, and a cluster that allows what
     * no ACL names. A custom authorizer that hides ids its ACLs do not mention stays unnoticed.
     *
     * <p>A failure that says nothing about the account is thrown.
     */
    TransactionSight transactionSight(UUID clusterId) {
        Admin admin = admin(clusterId);
        String unled = coordinatorGap(admin);
        if (unled != null) {
            return new TransactionSight(HangingVerdict.NOT_CHECKED, unled);
        }
        Questions questions = questions(admin);
        // Asked also where they are not all known: a refusal is the more exact answer.
        if (!mayDescribeAll(admin, List.copyOf(questions.ids()))) {
            return new TransactionSight(HangingVerdict.MAY_BE_RUNNING, IDS_REFUSED);
        }
        return questions.gap() == null
                ? new TransactionSight(HangingVerdict.HANGING, null)
                : new TransactionSight(HangingVerdict.NOT_CHECKED, questions.gap());
    }

    /** The transactional ids to ask about, and why they are not all that matter, or null when they are. */
    private record Questions(Set<String> ids, String gap) {
        /** Only the id nobody uses. */
        static Questions unusedOnly(String gap) {
            return new Questions(KafkaAclRegions.names(Set.of(), Set.of()), gap);
        }
    }

    /**
     * Why the list of transactions may be incomplete whatever the account may do, or null. A cluster without the
     * coordinator's topic has lost its record of every transaction, so none can be told to hang.
     */
    private static String coordinatorGap(Admin admin) {
        try {
            boolean led = ask(admin.describeTopics(
                                    List.of(TRANSACTION_STATE), new DescribeTopicsOptions().timeoutMs(QUESTION_MS))
                            .topicNameValues()
                            .get(TRANSACTION_STATE))
                    .partitions()
                    .stream()
                    .allMatch(p -> p.leader() != null && !p.leader().isEmpty());
            return led ? null : NO_LEADER;
        } catch (ExecutionException e) {
            return switch (e.getCause()) {
                case UnknownTopicOrPartitionException _ -> NO_STATE_TOPIC;
                case TopicAuthorizationException _ -> STATE_TOPIC_REFUSED;
                case Throwable other -> throw translated(other);
            };
        }
    }

    /**
     * The ids to ask about, from the ACLs on transactional ids. An authorizer that keeps its rules elsewhere cannot list
     * them, which the broker answers with an error of its own.
     */
    private static Questions questions(Admin admin) {
        AclBindingFilter onTransactionalIds = new AclBindingFilter(
                new ResourcePatternFilter(ResourceType.TRANSACTIONAL_ID, null, PatternType.ANY),
                AccessControlEntryFilter.ANY);
        try {
            Set<String> literals = new HashSet<>();
            Set<String> prefixes = new HashSet<>();
            ask(admin.describeAcls(onTransactionalIds, new DescribeAclsOptions().timeoutMs(QUESTION_MS))
                            .values())
                    .forEach(acl -> (acl.pattern().patternType() == PatternType.PREFIXED ? prefixes : literals)
                            .add(acl.pattern().name()));
            Set<String> ids = KafkaAclRegions.names(literals, prefixes);
            return ids.size() > MAX_QUESTIONS ? Questions.unusedOnly(TOO_MANY_ACLS) : new Questions(ids, null);
        } catch (ExecutionException e) {
            return switch (e.getCause()) {
                // No authorizer: nobody is refused anything.
                case SecurityDisabledException _ -> Questions.unusedOnly(null);
                case AuthorizationException _ -> Questions.unusedOnly(ACLS_REFUSED);
                case UnknownServerException _ -> Questions.unusedOnly(ACLS_NOT_LISTED);
                case UnsupportedVersionException _ -> Questions.unusedOnly(ACLS_NOT_LISTED);
                case Throwable other -> throw translated(other);
            };
        }
    }

    /** Whether the cluster refuses none of the ids; one that does not exist is an answer too. */
    private static boolean mayDescribeAll(Admin admin, List<String> ids) {
        for (int from = 0; from < ids.size(); from += QUESTIONS_AT_ONCE) {
            List<String> chunk = ids.subList(from, Math.min(ids.size(), from + QUESTIONS_AT_ONCE));
            DescribeTransactionsResult answers =
                    admin.describeTransactions(chunk, new DescribeTransactionsOptions().timeoutMs(QUESTION_MS));
            RuntimeException failure = null;
            for (String id : chunk) {
                try {
                    ask(answers.description(id));
                } catch (ExecutionException e) {
                    switch (e.getCause()) {
                        case TransactionalIdNotFoundException _ -> {
                            // The account may describe it: nobody uses it.
                        }
                        case TransactionalIdAuthorizationException _ -> {
                            return false;
                        }
                        // A refusal of another id says more than this failure does.
                        case Throwable other -> failure = translated(other);
                    }
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
        return true;
    }

    private Admin admin(UUID clusterId) {
        return gateway.cluster(clusterId)
                .unwrap(Admin.class)
                .orElseThrow(() -> new IllegalStateException("This cluster offers no Kafka admin client."));
    }

    private static GroupMember member(MemberDescription m) {
        return new GroupMember(
                m.consumerId(),
                m.clientId(),
                m.host(),
                partitions(m.assignment().topicPartitions()));
    }

    private static GroupMember member(ShareMemberDescription m) {
        return new GroupMember(
                m.consumerId(),
                m.clientId(),
                m.host(),
                partitions(m.assignment().topicPartitions()));
    }

    private static List<String> partitions(Collection<TopicPartition> assigned) {
        return assigned.stream().map(TopicPartition::toString).sorted().toList();
    }

    private static Setting setting(ConfigEntry e) {
        String fallback = e.synonyms().stream()
                .filter(s -> s.source() != ConfigEntry.ConfigSource.DYNAMIC_TOPIC_CONFIG)
                .map(ConfigSynonym::value)
                .findFirst()
                .orElse(null);
        ConfigSource source =
                switch (e.source()) {
                    case DYNAMIC_TOPIC_CONFIG -> ConfigSource.TOPIC;
                    case DYNAMIC_BROKER_CONFIG, DYNAMIC_DEFAULT_BROKER_CONFIG -> ConfigSource.BROKER_DEFAULT;
                    case STATIC_BROKER_CONFIG -> ConfigSource.STATIC;
                    default -> ConfigSource.DEFAULT;
                };
        return new Setting(
                e.name(),
                e.isSensitive() ? null : e.value(),
                source,
                e.isSensitive() ? null : fallback,
                e.isReadOnly(),
                e.isSensitive());
    }

    private static <T> T await(KafkaFuture<T> future) {
        try {
            return ask(future);
        } catch (ExecutionException e) {
            throw translated(e.getCause());
        }
    }

    private static RuntimeException translated(Throwable failure) {
        return KafkaFailures.translate(KafkaErrors.of(failure, null));
    }

    /** The answer, with the cluster's own refusal left to the caller. */
    private static <T> T ask(KafkaFuture<T> future) throws ExecutionException {
        try {
            return future.get(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the cluster.", e);
        } catch (TimeoutException e) {
            throw new IllegalStateException("The cluster did not answer in time.", e);
        }
    }
}
