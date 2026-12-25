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
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.AlterConfigsOptions;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.ConfigEntry.ConfigSynonym;
import org.apache.kafka.clients.admin.DescribeAclsOptions;
import org.apache.kafka.clients.admin.DescribeConsumerGroupsOptions;
import org.apache.kafka.clients.admin.DescribeTopicsOptions;
import org.apache.kafka.clients.admin.DescribeTransactionsOptions;
import org.apache.kafka.clients.admin.DescribeTransactionsResult;
import org.apache.kafka.clients.admin.ListGroupsOptions;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.clients.admin.ShareMemberDescription;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.acl.AccessControlEntryFilter;
import org.apache.kafka.common.acl.AclBinding;
import org.apache.kafka.common.acl.AclBindingFilter;
import org.apache.kafka.common.acl.AclOperation;
import org.apache.kafka.common.acl.AclPermissionType;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.GroupAuthorizationException;
import org.apache.kafka.common.errors.GroupIdNotFoundException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.SecurityDisabledException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.apache.kafka.common.errors.TransactionalIdAuthorizationException;
import org.apache.kafka.common.errors.TransactionalIdNotFoundException;
import org.apache.kafka.common.errors.UnknownServerException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.errors.UnsupportedVersionException;
import org.apache.kafka.common.resource.PatternType;
import org.apache.kafka.common.resource.ResourcePattern;
import org.apache.kafka.common.resource.ResourcePatternFilter;
import org.apache.kafka.common.resource.ResourceType;
import org.springframework.stereotype.Component;

/**
 * What the broker SDK's neutral model does not carry, read from the connection's own admin client (ADR-0208): a group
 * member's partitions, a setting's source, default and sensitivity, and the broker's validation of a change. The
 * client belongs to the connection; it is never closed here. Only this class and {@link KafkaTopicBatches} name what the client answers with.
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

    /**
     * The most names asked about for one kind of list, one after the other until one is refused, since a broker logs
     * each refusal. Rules beyond these are not noticed.
     */
    static final int MAX_NAMES = 20;

    static final String TRANSACTION_STATE = "__transaction_state";
    static final String GROUP_STATE = "__consumer_offsets";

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

    /** How much of a list the account sees. */
    enum Sight {
        /** Everything, as far as the cluster can tell. */
        ALL,
        /** What it was granted: it is refused a name nobody uses. */
        GRANTED,
        /** Not what some rule names: it is refused that name, and not one nobody uses. */
        RULED,
        /** Not known, because finding out could create a topic on the cluster. */
        UNSURE
    }

    /**
     * What the account sees of each kind of list.
     *
     * @param groups the groups it may read
     * @param everyGroupListed whether the cluster lists every group to it, those it may not read too
     */
    record ListSight(Sight topics, Sight groups, boolean everyGroupListed, Sight transactions) {}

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

    /**
     * How much of the topics, groups and transactional ids the account sees (ADR-0303). Kafka leaves out what the
     * account may not describe without saying so, but refuses it when asked by name, so a name nobody uses is asked
     * about, and where the account may read the ACLs, some of the names those are on. Nothing is created.
     *
     * <p>A failure that says nothing about the account is thrown.
     */
    ListSight listSight(UUID clusterId) {
        Admin admin = admin(clusterId);
        Rules rules = rules(admin);
        if (rules.access() == RuleAccess.NO_AUTHORIZER) {
            return new ListSight(Sight.ALL, Sight.ALL, true, Sight.ALL);
        }
        Sight topics = sight(rules, ResourceType.TOPIC, name -> topic(admin, name));
        // Kafka lists every group to an account that may describe the cluster, which reading the ACLs needs too. It
        // still refuses it the members and offsets of a group it may not describe.
        boolean everyGroupListed = rules.access() == RuleAccess.ALLOWED;
        Sight groups = coordinated(
                topic(admin, GROUP_STATE),
                () -> any(admin.listGroups(new ListGroupsOptions().timeoutMs(QUESTION_MS))
                        .all()),
                () -> sight(rules, ResourceType.GROUP, name -> group(admin, name)));
        if (everyGroupListed && groups == Sight.UNSURE) {
            // Every group is listed, and there is none.
            groups = Sight.ALL;
        }
        // The transactions are not listed to find out: the broker logs a line for each id it leaves out of that list.
        Sight transactions = coordinated(
                topic(admin, TRANSACTION_STATE),
                () -> false,
                () -> sight(rules, ResourceType.TRANSACTIONAL_ID, name -> transaction(admin, name)));
        return new ListSight(topics, groups, everyGroupListed, transactions);
    }

    private enum RuleAccess {
        NO_AUTHORIZER,
        REFUSED,
        /** The account may read them, whether or not the authorizer can list them. */
        ALLOWED
    }

    private record Rules(RuleAccess access, Collection<AclBinding> acls) {}

    private static Rules rules(Admin admin) {
        try {
            return new Rules(
                    RuleAccess.ALLOWED,
                    ask(admin.describeAcls(AclBindingFilter.ANY, new DescribeAclsOptions().timeoutMs(QUESTION_MS))
                            .values()));
        } catch (ExecutionException e) {
            return switch (e.getCause()) {
                case SecurityDisabledException _ -> new Rules(RuleAccess.NO_AUTHORIZER, List.of());
                case AuthorizationException _ -> new Rules(RuleAccess.REFUSED, List.of());
                // The account is checked first, so this is an authorizer that keeps its rules elsewhere.
                case UnknownServerException _ -> new Rules(RuleAccess.ALLOWED, List.of());
                case Throwable other -> throw translated(other);
            };
        }
    }

    private static Sight sight(Rules rules, ResourceType type, Function<String, Answer> question) {
        Iterator<String> names = names(rules, type).iterator();
        if (question.apply(names.next()) == Answer.REFUSED) {
            return Sight.GRANTED;
        }
        while (names.hasNext()) {
            if (question.apply(names.next()) == Answer.REFUSED) {
                return Sight.RULED;
            }
        }
        return Sight.ALL;
    }

    /**
     * A name nobody uses, then those the rules are on: first where a rule denies, then the rest, which matter on a
     * cluster that allows what no rule names. In one order every time, so the answer does not change by itself.
     */
    private static List<String> names(Rules rules, ResourceType type) {
        List<AclBinding> onType = rules.acls().stream()
                .filter(acl -> acl.pattern().resourceType() == type)
                .toList();
        Set<String> every = regions(onType.stream());
        Set<String> names = new LinkedHashSet<>();
        names.add(every.iterator().next());
        names.addAll(regions(onType.stream()
                .filter(acl -> acl.entry().permissionType() == AclPermissionType.DENY)
                .filter(acl -> Set.of(AclOperation.DESCRIBE, AclOperation.ALL)
                        .contains(acl.entry().operation()))));
        names.addAll(every);
        return names.stream().limit(MAX_NAMES).toList();
    }

    private static Set<String> regions(Stream<AclBinding> acls) {
        Map<Boolean, Set<String>> byPrefix = acls.map(AclBinding::pattern)
                .collect(Collectors.partitioningBy(
                        p -> p.patternType() == PatternType.PREFIXED,
                        Collectors.mapping(ResourcePattern::name, Collectors.toCollection(TreeSet::new))));
        return KafkaAclRegions.names(byPrefix.get(false), byPrefix.get(true));
    }

    /**
     * What the account sees of names a coordinator keeps. Asking about one it may describe creates the coordinator's
     * topic where there is none, so it is asked only where that topic is known to exist: the account is shown it, or
     * is listed a name.
     */
    private static Sight coordinated(Answer stateTopic, BooleanSupplier listed, Supplier<Sight> sight) {
        return switch (stateTopic) {
            case MISSING -> Sight.ALL;
            case FOUND -> sight.get();
            case REFUSED -> listed.getAsBoolean() ? sight.get() : Sight.UNSURE;
        };
    }

    private static boolean any(KafkaFuture<? extends Collection<?>> listing) {
        try {
            return !ask(listing).isEmpty();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof UnsupportedVersionException) {
                return false;
            }
            throw translated(e.getCause());
        }
    }

    /** What the cluster says about a name. */
    private enum Answer {
        FOUND,
        /** The account would be told if it existed. */
        MISSING,
        REFUSED
    }

    private static Answer topic(Admin admin, String name) {
        return answer(admin.describeTopics(List.of(name), new DescribeTopicsOptions().timeoutMs(QUESTION_MS))
                .topicNameValues()
                .get(name));
    }

    private static Answer group(Admin admin, String name) {
        return answer(
                admin.describeConsumerGroups(List.of(name), new DescribeConsumerGroupsOptions().timeoutMs(QUESTION_MS))
                        .describedGroups()
                        .get(name));
    }

    private static Answer transaction(Admin admin, String name) {
        return answer(
                admin.describeTransactions(List.of(name), new DescribeTransactionsOptions().timeoutMs(QUESTION_MS))
                        .description(name));
    }

    private static Answer answer(KafkaFuture<?> future) {
        try {
            ask(future);
            return Answer.FOUND;
        } catch (ExecutionException e) {
            return switch (e.getCause()) {
                case TopicAuthorizationException _,
                        GroupAuthorizationException _,
                        TransactionalIdAuthorizationException _ -> Answer.REFUSED;
                // A name a rule is on need not be a valid one, and a release before 3.0 has no transactions to list.
                case UnknownTopicOrPartitionException _,
                        InvalidTopicException _,
                        GroupIdNotFoundException _,
                        TransactionalIdNotFoundException _,
                        UnsupportedVersionException _ -> Answer.MISSING;
                case Throwable other -> throw translated(other);
            };
        }
    }

    Admin admin(UUID clusterId) {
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

    static Setting setting(ConfigEntry e) {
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

    static RuntimeException translated(Throwable failure) {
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
