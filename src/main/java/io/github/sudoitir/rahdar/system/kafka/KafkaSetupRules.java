package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.platform.clusters.SetupCategory;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding.Evidence;
import io.github.sudoitir.rahdar.platform.clusters.SetupNotAssessed;
import io.github.sudoitir.rahdar.platform.clusters.SetupSeverity;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The mistakes in a Kafka cluster's setup that cost data or uptime. Pure: what was read goes in, findings come out. A
 * setting that was not read is not assessed, and never counts as fine.
 */
final class KafkaSetupRules {

    static final String ONE_BROKER = "KAFKA_ONE_BROKER";
    static final String TOPIC_ONE_REPLICA = "KAFKA_TOPIC_ONE_REPLICA";
    static final String INTERNAL_ONE_REPLICA = "KAFKA_INTERNAL_TOPIC_ONE_REPLICA";
    static final String BELOW_MIN_ISR = "KAFKA_PARTITIONS_BELOW_MIN_ISR";
    static final String NO_SPARE_REPLICA = "KAFKA_NO_SPARE_REPLICA";
    static final String MIN_ISR_ONE = "KAFKA_MIN_ISR_ONE";
    static final String UNCLEAN_ELECTION = "KAFKA_UNCLEAN_ELECTION";
    static final String DEFAULT_ONE_REPLICA = "KAFKA_DEFAULT_ONE_REPLICA";
    static final String AUTO_CREATE = "KAFKA_AUTO_CREATE_TOPICS";
    static final String BROKERS_DIFFER = "KAFKA_BROKERS_DIFFER";
    static final String NO_RACK = "KAFKA_NO_RACK";
    static final String NO_AUTHORIZER = "KAFKA_NO_AUTHORIZER";
    static final String PLAINTEXT = "KAFKA_PLAINTEXT_LISTENER";
    static final String ZOOKEEPER = "KAFKA_ZOOKEEPER";

    static final List<String> CODES = List.of(
            ONE_BROKER,
            TOPIC_ONE_REPLICA,
            INTERNAL_ONE_REPLICA,
            BELOW_MIN_ISR,
            NO_SPARE_REPLICA,
            MIN_ISR_ONE,
            UNCLEAN_ELECTION,
            DEFAULT_ONE_REPLICA,
            AUTO_CREATE,
            BROKERS_DIFFER,
            NO_RACK,
            NO_AUTHORIZER,
            PLAINTEXT,
            ZOOKEEPER);

    private static final List<String> OF_TOPICS = List.of(TOPIC_ONE_REPLICA, INTERNAL_ONE_REPLICA);
    private static final List<String> OF_TOPIC_SETTINGS = List.of(NO_SPARE_REPLICA, MIN_ISR_ONE, UNCLEAN_ELECTION);
    private static final List<String> OF_BROKER_SETTINGS =
            List.of(DEFAULT_ONE_REPLICA, AUTO_CREATE, BROKERS_DIFFER, NO_RACK, NO_AUTHORIZER, PLAINTEXT);

    static final String MIN_ISR = "min.insync.replicas";
    static final String UNCLEAN = "unclean.leader.election.enable";
    static final String AUTHORIZER = "authorizer.class.name";
    static final String LISTENERS = "listeners";
    static final String PROTOCOLS = "listener.security.protocol.map";
    static final String RACK = "broker.rack";
    private static final String DEFAULT_REPLICAS = "default.replication.factor";
    private static final String CREATES_TOPICS = "auto.create.topics.enable";

    /** Settings that decide what happens to data, and that a client must find the same on every broker. */
    private static final List<String> SAME_EVERYWHERE = List.of(
            MIN_ISR,
            UNCLEAN,
            DEFAULT_REPLICAS,
            CREATES_TOPICS,
            "num.partitions",
            "log.retention.ms",
            "log.retention.minutes",
            "log.retention.hours",
            "log.retention.bytes",
            "message.max.bytes",
            "offsets.retention.minutes",
            AUTHORIZER);

    private static final Set<String> LEFT_OUT_WHEN_NOT_SET = Set.of("log.retention.ms", "log.retention.minutes");

    /** How many topics or partitions a finding names; the rest is counted. */
    private static final int NAMED = 10;

    /** Below three brokers a second in-sync replica leaves no broker to spare, so the advice would stop writes. */
    private static final int ENOUGH_BROKERS = 3;

    private KafkaSetupRules() {}

    /**
     * @param settings the topic's settings, or null when the account may not read them
     */
    record Topic(
            String name,
            long replicas,
            boolean internal,
            @Nullable Map<String, String> settings) {

        @Nullable Long minIsr() {
            return settings == null ? null : number(settings.get(MIN_ISR));
        }
    }

    /** @param brokers the numbers of the brokers that hold a replica, running or not */
    record Partition(String topic, String name, Set<Integer> brokers, int inSync) {

        int replicas() {
            return brokers.size();
        }
    }

    /**
     * What was read of a cluster. A part that could not be read is null, with the reason in {@code unread} under the name
     * of the part.
     *
     * @param brokers how many brokers the cluster has
     * @param settings each broker's settings, by the broker's name
     * @param kraft whether the cluster keeps its metadata itself, and not in ZooKeeper
     */
    record Read(
            int brokers,
            @Nullable Boolean kraft,
            @Nullable List<Topic> topics,
            @Nullable List<Partition> partitions,
            @Nullable Map<String, Map<String, String>> settings,
            Map<String, String> unread) {

        static final String TOPICS = "topics";
        static final String PARTITIONS = "partitions";
        static final String SETTINGS = "settings";
        static final String MODE = "mode";
    }

    /** @param skipped the codes that could not be judged at all, so that an earlier finding of theirs still stands */
    record Result(List<SetupFinding> findings, List<SetupNotAssessed> notAssessed, Set<String> skipped) {}

    static Result evaluate(Read read) {
        List<SetupFinding> found = new ArrayList<>();
        List<SetupNotAssessed> not = new ArrayList<>();
        if (read.brokers() == 1) {
            found.add(finding(
                    ONE_BROKER,
                    SetupCategory.HIGH_AVAILABILITY,
                    SetupSeverity.WARNING,
                    "The cluster has one broker",
                    "While it is down nothing can be written or read, and losing its disk loses every record.",
                    List.of(new Evidence(null, "brokers", "1")),
                    "Run at least three brokers, then give each topic three replicas.",
                    null,
                    List.of("One broker is fine for development.")));
        }
        zookeeper(read, found, not);
        topics(read, found, not);
        belowMinimum(read, found, not);
        brokers(read, found, not);
        return new Result(found, not, skipped(read));
    }

    private static Set<String> skipped(Read read) {
        Set<String> skipped = new HashSet<>();
        if (read.topics() == null) {
            skipped.addAll(OF_TOPICS);
        }
        if (read.topics() == null
                || (!read.topics().isEmpty() && read.topics().stream().allMatch(t -> t.settings() == null))) {
            skipped.addAll(OF_TOPIC_SETTINGS);
            skipped.add(BELOW_MIN_ISR);
        }
        if (read.partitions() == null) {
            skipped.add(BELOW_MIN_ISR);
        }
        if (read.kraft() == null) {
            skipped.add(ZOOKEEPER);
        }
        if (read.settings() == null || read.settings().isEmpty()) {
            skipped.addAll(OF_BROKER_SETTINGS);
        }
        return skipped;
    }

    private static void zookeeper(Read read, List<SetupFinding> found, List<SetupNotAssessed> not) {
        if (read.kraft() == null) {
            unread(not, List.of(ZOOKEEPER), read, Read.MODE);
        } else if (!read.kraft()) {
            found.add(finding(
                    ZOOKEEPER,
                    SetupCategory.UPGRADE,
                    SetupSeverity.WARNING,
                    "The cluster needs ZooKeeper, which Kafka 4 does not have",
                    "It cannot be upgraded past 3.9, and gets no fixes once that release is out of support.",
                    List.of(new Evidence(null, "metadata", "ZooKeeper")),
                    "Upgrade to 3.9, move the metadata to KRaft controllers, and then upgrade to 4.",
                    null,
                    List.of(
                            "There is no way back once the migration is finished.",
                            "A service that only speaks Kafka's protocol can look like this too.")));
        }
    }

    // ---- topics --------------------------------------------------------------------------------------

    private static void topics(Read read, List<SetupFinding> found, List<SetupNotAssessed> not) {
        List<Topic> topics = read.topics();
        if (topics == null) {
            unread(not, OF_TOPICS, read, Read.TOPICS);
            unread(not, OF_TOPIC_SETTINGS, read, Read.TOPICS);
            return;
        }
        // With one broker there is nowhere to put a second copy, and the cluster's own finding says so.
        if (read.brokers() > 1) {
            replicas(topics, read.brokers(), found);
        }
        List<Topic> readable = topics.stream().filter(t -> t.settings() != null).toList();
        if (readable.size() < topics.size()) {
            String reason = (topics.size() - readable.size()) + " of " + topics.size()
                    + " topics did not let Rahdar's account read their settings.";
            OF_TOPIC_SETTINGS.forEach(code -> not.add(new SetupNotAssessed(code, SetupChecks.CLUSTER, reason)));
        }
        settings(readable, read.brokers(), found);
    }

    private static void replicas(List<Topic> topics, int brokers, List<SetupFinding> found) {
        boolean enough = brokers >= ENOUGH_BROKERS;
        List<Topic> single = topics.stream().filter(t -> t.replicas() == 1).toList();
        List<Topic> internal = single.stream().filter(Topic::internal).toList();
        if (!internal.isEmpty()) {
            found.add(finding(
                    INTERNAL_ONE_REPLICA,
                    SetupCategory.HIGH_AVAILABILITY,
                    SetupSeverity.CRITICAL,
                    "Kafka's own topics have one replica",
                    "When a broker that holds a part of them stops, the groups or transactions kept there stop too. If"
                            + " its disk is lost, committed offsets are lost and consumers start over or skip.",
                    named(internal, "replicas", t -> "1"),
                    enough
                            ? "Move them to three replicas with a partition reassignment, and set"
                                    + " offsets.topic.replication.factor and transaction.state.log.replication.factor to 3."
                            : "Move them to two replicas with a partition reassignment. With a third broker, make it three.",
                    null,
                    List.of()));
        }
        List<Topic> own = single.stream().filter(t -> !t.internal()).toList();
        if (!own.isEmpty()) {
            found.add(finding(
                    TOPIC_ONE_REPLICA,
                    SetupCategory.DURABILITY,
                    SetupSeverity.CRITICAL,
                    counted(own.size(), "topic has", "topics have") + " one replica",
                    "When the broker that holds a partition stops, the partition cannot be written or read. If its disk"
                            + " is lost, the records are gone.",
                    named(own, "replicas", t -> "1"),
                    enough
                            ? "Give each topic three replicas with a partition reassignment."
                            : "Give each topic two replicas with a partition reassignment. With a third broker, make it"
                                    + " three.",
                    null,
                    List.of("A topic whose records can be produced again may have one replica on purpose.")));
        }
    }

    private static void settings(List<Topic> topics, int brokers, List<SetupFinding> found) {
        List<Topic> noSpare = replicated(topics, t -> t.minIsr() >= t.replicas());
        if (!noSpare.isEmpty()) {
            boolean three = noSpare.stream().allMatch(t -> t.replicas() >= ENOUGH_BROKERS);
            found.add(finding(
                    NO_SPARE_REPLICA,
                    SetupCategory.HIGH_AVAILABILITY,
                    SetupSeverity.WARNING,
                    counted(noSpare.size(), "topic stops", "topics stop") + " taking writes when one broker is down",
                    "Every replica must be in sync, so a restart of any broker that holds one refuses producers that"
                            + " wait for all replicas.",
                    named(noSpare, "replicas / " + MIN_ISR, t -> t.replicas() + " / " + t.minIsr()),
                    three
                            ? "Keep " + MIN_ISR + " one below the number of replicas: 2 of 3."
                            : "Add a third replica and keep " + MIN_ISR
                                    + " at 2. With two replicas a lower minimum takes writes"
                                    + " that only one broker has.",
                    three ? MIN_ISR + "=2" : null,
                    List.of()));
        }
        List<Topic> one = brokers < ENOUGH_BROKERS ? List.of() : replicated(topics, t -> t.minIsr() == 1);
        if (!one.isEmpty()) {
            found.add(finding(
                    MIN_ISR_ONE,
                    SetupCategory.DURABILITY,
                    SetupSeverity.WARNING,
                    counted(one.size(), "topic accepts", "topics accept") + " records that only one broker has",
                    "When the other replicas are behind, a record is confirmed with one copy, also to a producer that"
                            + " waits for all replicas. Losing that broker then loses the record.",
                    named(one, "replicas / " + MIN_ISR, t -> t.replicas() + " / 1"),
                    "Set " + MIN_ISR + " to 2 on topics with three replicas.",
                    MIN_ISR + "=2",
                    List.of("With two replicas, 2 would stop writes while one broker is down: add a third first.")));
        }
        List<Topic> unclean = topics.stream()
                .filter(t -> t.replicas() > 1 && "true".equals(t.settings().get(UNCLEAN)))
                .toList();
        if (!unclean.isEmpty()) {
            found.add(finding(
                    UNCLEAN_ELECTION,
                    SetupCategory.DURABILITY,
                    SetupSeverity.CRITICAL,
                    counted(unclean.size(), "topic may elect", "topics may elect") + " a leader that misses records",
                    "When no in-sync replica is left, one that is behind takes over. The records it does not have are"
                            + " lost without an error.",
                    named(unclean, UNCLEAN, t -> "true"),
                    "Turn it off, unless being available matters more than keeping every record.",
                    UNCLEAN + "=false",
                    List.of()));
        }
    }

    /** The topics with more than one replica whose minimum is known and meets the test. */
    private static List<Topic> replicated(List<Topic> topics, Predicate<Topic> test) {
        return topics.stream()
                .filter(t -> t.replicas() > 1 && t.minIsr() != null && test.test(t))
                .toList();
    }

    private static void belowMinimum(Read read, List<SetupFinding> found, List<SetupNotAssessed> not) {
        if (read.partitions() == null || read.topics() == null) {
            unread(not, List.of(BELOW_MIN_ISR), read, read.partitions() == null ? Read.PARTITIONS : Read.TOPICS);
            return;
        }
        Map<String, Long> minimum = read.topics().stream()
                .filter(t -> t.minIsr() != null)
                .collect(Collectors.toMap(Topic::name, Topic::minIsr, (a, b) -> a));
        List<Partition> below = read.partitions().stream()
                // More than there are replicas is taken for all of them, as Kafka does from 3.7.
                .filter(p ->
                        minimum.containsKey(p.topic()) && p.inSync() < Math.min(p.replicas(), minimum.get(p.topic())))
                .toList();
        if (minimum.size() < read.topics().size()) {
            not.add(new SetupNotAssessed(
                    BELOW_MIN_ISR, SetupChecks.CLUSTER, "The minimum of some topics could not be read."));
        }
        Set<String> listed = read.partitions().stream().map(Partition::topic).collect(Collectors.toSet());
        long unlisted =
                read.topics().stream().filter(t -> !listed.contains(t.name())).count();
        if (unlisted > 0) {
            not.add(new SetupNotAssessed(
                    BELOW_MIN_ISR,
                    SetupChecks.CLUSTER,
                    String.format(Locale.ROOT, "The partitions of %,d topics were not read.", unlisted)));
        }
        if (!below.isEmpty()) {
            List<Evidence> evidence = new ArrayList<>();
            below.stream()
                    .limit(NAMED)
                    .forEach(p -> evidence.add(new Evidence(
                            p.name(),
                            "in-sync replicas",
                            p.inSync() + " of " + p.replicas() + ", " + minimum.get(p.topic()) + " needed")));
            more(evidence, below.size());
            found.add(finding(
                    BELOW_MIN_ISR,
                    SetupCategory.HIGH_AVAILABILITY,
                    SetupSeverity.CRITICAL,
                    counted(below.size(), "partition refuses", "partitions refuse") + " writes now",
                    "They have fewer in-sync replicas than the topic asks for, so producers that wait for all replicas"
                            + " get an error.",
                    evidence,
                    "Bring back the brokers that hold the missing replicas. Lowering the minimum lets writes through"
                            + " with fewer copies.",
                    null,
                    List.of()));
        }
    }

    // ---- brokers -------------------------------------------------------------------------------------

    private static void brokers(Read read, List<SetupFinding> found, List<SetupNotAssessed> not) {
        Map<String, Map<String, String>> brokers = read.settings();
        if (brokers == null || brokers.isEmpty()) {
            unread(not, OF_BROKER_SETTINGS, read, Read.SETTINGS);
            return;
        }
        if (read.brokers() >= ENOUGH_BROKERS) {
            onSome(
                    brokers,
                    DEFAULT_REPLICAS,
                    "1"::equals,
                    evidence -> found.add(finding(
                            DEFAULT_ONE_REPLICA,
                            SetupCategory.DURABILITY,
                            SetupSeverity.WARNING,
                            "New topics get one replica unless someone asks for more",
                            "A topic made without a number of replicas loses its records with one disk.",
                            evidence,
                            "Set " + DEFAULT_REPLICAS + " to 3 on every broker.",
                            DEFAULT_REPLICAS + "=3",
                            List.of())));
            racks(brokers, found);
        }
        onSome(
                brokers,
                CREATES_TOPICS,
                "true"::equals,
                evidence -> found.add(finding(
                        AUTO_CREATE,
                        SetupCategory.MESSAGE_SAFETY,
                        SetupSeverity.INFO,
                        "A mistyped name creates a topic",
                        "A producer with a wrong topic name gets no error. Its records go to a new topic that nobody reads.",
                        evidence,
                        "Turn it off and create topics on purpose.",
                        CREATES_TOPICS + "=false",
                        List.of("Kafka Streams and Connect create their own topics and do not need this."))));
        differing(brokers, found);
        security(brokers, found, not);
    }

    private static void racks(Map<String, Map<String, String>> brokers, List<SetupFinding> found) {
        // Kafka leaves out a rack that is not set, so only a broker that tells its other settings says anything by it.
        boolean none = brokers.values().stream().allMatch(s -> blank(s.get(RACK)) && s.containsKey(LISTENERS));
        if (none) {
            found.add(finding(
                    NO_RACK,
                    SetupCategory.HIGH_AVAILABILITY,
                    SetupSeverity.INFO,
                    "Kafka does not know which brokers fail together",
                    "It can put every replica of a partition in one rack or zone, and one outage then takes them all.",
                    List.of(new Evidence(null, RACK, "(not set on any broker)")),
                    "Set " + RACK
                            + " on each broker to its rack or availability zone. Replicas that exist stay where they"
                            + " are until you move them.",
                    RACK + "=<zone>",
                    List.of("In one rack or zone this changes nothing.")));
        }
    }

    private static void differing(Map<String, Map<String, String>> brokers, List<SetupFinding> found) {
        List<Evidence> evidence = new ArrayList<>();
        for (String setting : SAME_EVERYWHERE) {
            if (!LEFT_OUT_WHEN_NOT_SET.contains(setting)
                    && !brokers.values().stream().allMatch(s -> s.containsKey(setting))) {
                continue;
            }
            Map<String, String> values = new TreeMap<>();
            brokers.forEach(
                    (broker, settings) -> values.put(broker, Objects.toString(settings.get(setting), "(not set)")));
            if (values.values().stream().distinct().count() > 1) {
                values.forEach((broker, value) -> evidence.add(new Evidence(broker, setting, value)));
            }
        }
        if (!evidence.isEmpty()) {
            found.add(finding(
                    BROKERS_DIFFER,
                    SetupCategory.CLUSTERING,
                    SetupSeverity.WARNING,
                    "Brokers disagree on settings that should be the same",
                    "What happens to a topic then depends on the broker that leads it or creates it, and changes when the"
                            + " leader moves.",
                    evidence,
                    "Give every broker the same value. A default for the whole cluster does it for settings that can change"
                            + " without a restart.",
                    null,
                    List.of("This is expected for a short while during a rolling change.")));
        }
    }

    private static void security(
            Map<String, Map<String, String>> brokers, List<SetupFinding> found, List<SetupNotAssessed> not) {
        // Kafka gives an authorizer that is not set as an empty value. One that is missing was kept from us.
        List<Evidence> open = new ArrayList<>();
        List<Evidence> plain = new ArrayList<>();
        brokers.forEach((broker, settings) -> {
            String authorizer = settings.get(AUTHORIZER);
            if (authorizer != null && authorizer.isBlank()) {
                open.add(new Evidence(broker, AUTHORIZER, "(not set)"));
            }
            unencrypted(settings).forEach(listener -> plain.add(new Evidence(broker, LISTENERS, listener)));
        });
        if (!open.isEmpty()) {
            found.add(finding(
                    NO_AUTHORIZER,
                    SetupCategory.SECURITY,
                    SetupSeverity.WARNING,
                    "Anyone who can connect may do anything",
                    "Without an authorizer Kafka checks no permission: every client may read, write and delete every topic.",
                    open,
                    "First set up authentication, and name the brokers, the controllers and your administrators in"
                            + " super.users. Then set an authorizer on every broker and controller, with"
                            + " allow.everyone.if.no.acl.found=true. Add the ACLs your clients need, and set that to false"
                            + " last.",
                    null,
                    List.of("In another order this locks out clients, and the brokers themselves.")));
        }
        if (!plain.isEmpty()) {
            found.add(finding(
                    PLAINTEXT,
                    SetupCategory.SECURITY,
                    SetupSeverity.INFO,
                    "Some listeners take connections without TLS",
                    "Records, and passwords sent with SASL/PLAIN, cross the network in clear.",
                    plain,
                    "Use SSL or SASL_SSL on listeners that can be reached from outside a trusted network.",
                    null,
                    List.of("A listener on a private network may be plaintext by design.")));
        }
        if (brokers.values().stream().noneMatch(s -> s.containsKey(AUTHORIZER))) {
            not.add(new SetupNotAssessed(
                    NO_AUTHORIZER, SetupChecks.CLUSTER, "The brokers did not say whether they have an authorizer."));
        }
        if (brokers.values().stream().allMatch(s -> blank(s.get(LISTENERS)))) {
            not.add(new SetupNotAssessed(
                    PLAINTEXT, SetupChecks.CLUSTER, "The brokers did not report their listeners."));
        }
    }

    /** The listeners of a broker that do not encrypt, each as {@code NAME://host:port}. */
    static List<String> unencrypted(Map<String, String> settings) {
        String listeners = settings.get(LISTENERS);
        if (blank(listeners)) {
            return List.of();
        }
        Map<String, String> protocols = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Arrays.stream(Objects.toString(settings.get(PROTOCOLS), "").split(","))
                .map(pair -> pair.split(":", 2))
                .filter(pair -> pair.length == 2)
                .forEach(pair -> protocols.put(pair[0].trim(), pair[1].trim()));
        return Arrays.stream(listeners.split(","))
                .map(String::trim)
                .filter(listener -> !listener.isEmpty())
                .filter(listener -> {
                    String name = listener.split("://", 2)[0];
                    // Without an entry in the map a listener is named after its protocol.
                    return protocols
                            .getOrDefault(name, name)
                            .toUpperCase(Locale.ROOT)
                            .endsWith("PLAINTEXT");
                })
                .toList();
    }

    // ---- words ---------------------------------------------------------------------------------------

    private static SetupFinding finding(
            String code,
            SetupCategory category,
            SetupSeverity severity,
            String title,
            String impact,
            List<Evidence> evidence,
            String recommendation,
            @Nullable String snippet,
            List<String> caveats) {
        return new SetupFinding(
                code,
                category,
                severity,
                SetupChecks.CLUSTER,
                title,
                impact,
                evidence,
                recommendation,
                snippet,
                caveats,
                false);
    }

    private static void onSome(
            Map<String, Map<String, String>> brokers,
            String setting,
            Predicate<String> wrong,
            Consumer<List<Evidence>> then) {
        List<Evidence> evidence = new ArrayList<>();
        brokers.forEach((broker, settings) -> {
            String value = settings.get(setting);
            if (value != null && wrong.test(value)) {
                evidence.add(new Evidence(broker, setting, value));
            }
        });
        if (!evidence.isEmpty()) {
            then.accept(evidence);
        }
    }

    private static List<Evidence> named(List<Topic> topics, String key, Function<Topic, String> value) {
        List<Evidence> evidence = new ArrayList<>();
        topics.stream()
                .sorted((a, b) -> a.name().compareTo(b.name()))
                .limit(NAMED)
                .forEach(t -> evidence.add(new Evidence(t.name(), key, value.apply(t))));
        more(evidence, topics.size());
        return evidence;
    }

    private static void more(List<Evidence> evidence, int all) {
        if (all > NAMED) {
            evidence.add(new Evidence("and " + (all - NAMED) + " more", "", ""));
        }
    }

    private static String counted(int n, String one, String many) {
        return String.format(Locale.ROOT, "%,d %s", n, n == 1 ? one : many);
    }

    private static void unread(List<SetupNotAssessed> not, List<String> codes, Read read, String part) {
        String reason = read.unread().getOrDefault(part, "The cluster's " + part + " could not be read.");
        codes.forEach(code -> not.add(new SetupNotAssessed(code, SetupChecks.CLUSTER, reason)));
    }

    private static boolean blank(@Nullable String value) {
        return value == null || value.isBlank();
    }

    private static @Nullable Long number(@Nullable String value) {
        try {
            return value == null ? null : Long.valueOf(value.trim());
        } catch (NumberFormatException _) {
            return null;
        }
    }
}
