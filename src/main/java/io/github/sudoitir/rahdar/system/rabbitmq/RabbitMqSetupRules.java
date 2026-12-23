package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.rahdar.platform.clusters.SetupCategory;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding.Evidence;
import io.github.sudoitir.rahdar.platform.clusters.SetupNotAssessed;
import io.github.sudoitir.rahdar.platform.clusters.SetupSeverity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * The mistakes in a RabbitMQ cluster's setup that cost data or uptime, and what stands in the way of its next upgrade.
 * Pure: what was read goes in, findings come out. A part that was not read is not assessed.
 */
final class RabbitMqSetupRules {

    static final String TWO_NODES = "RABBITMQ_TWO_NODES";
    static final String ONE_COPY = "RABBITMQ_QUEUE_ONE_COPY";
    static final String QUORUM_TOO_SMALL = "RABBITMQ_QUORUM_TOO_SMALL";
    static final String VERSIONS_DIFFER = "RABBITMQ_VERSIONS_DIFFER";
    static final String GUEST = "RABBITMQ_GUEST_USER";
    static final String FLAGS_OFF = "RABBITMQ_FEATURE_FLAGS_OFF";
    static final String MNESIA = "RABBITMQ_METADATA_IN_MNESIA";
    static final String DEPRECATED = "RABBITMQ_DEPRECATED_IN_USE";
    static final String TRANSIENT = "RABBITMQ_TRANSIENT_QUEUES";

    static final List<String> CODES = List.of(
            TWO_NODES, ONE_COPY, QUORUM_TOO_SMALL, VERSIONS_DIFFER, GUEST, FLAGS_OFF, MNESIA, DEPRECATED, TRANSIENT);

    /** A quorum of two is both of them, so a second node adds nothing before there is a third. */
    private static final int QUORUM = 3;

    /** How many queues a finding names; the rest is counted. */
    private static final int NAMED = 10;

    /** What to do about a feature that RabbitMQ takes away, by its own name for it. */
    private static final Map<String, String> INSTEAD = Map.of(
            "classic_queue_mirroring", "Move mirrored queues to quorum queues. From 4.0 they have one copy.",
            "global_qos", "Set the prefetch for each consumer, not for the channel.",
            "ram_node_type", "Change RAM nodes to disc nodes.",
            "transient_nonexcl_queues", "Declare the queues durable, or exclusive.",
            "management_metrics_collection", "Read the metrics of RabbitMQ with Prometheus.",
            "queue_master_locator", "Use queue-leader-locator.");

    /** The flag that moves the cluster's metadata to another store, which is more than turning a feature on. */
    private static final String KHEPRI = "khepri_db";

    /** The deprecated feature that is found, with the queues' names, in the queue list. */
    private static final String TRANSIENT_QUEUES = "transient_nonexcl_queues";

    private RabbitMqSetupRules() {}

    /**
     * @param name with its virtual host, such as {@code sales/orders}
     * @param copies the nodes that hold it
     */
    record Queue(String name, Type type, boolean durable, boolean exclusive, int copies) {}

    enum Type {
        CLASSIC,
        QUORUM
    }

    record Feature(String name, String phase) {}

    /**
     * What was read of a cluster. A part that could not be read is null, with the reason in {@code unread} under the name
     * of the part.
     *
     * @param nodes how many nodes the cluster has, running or not; 0 when that could not be read
     * @param versions the release of each node that runs and says it, by the node's name
     * @param administrators the names of the users with the administrator tag
     * @param flagsOff the stable feature flags that are not enabled
     * @param inUse the deprecated features that the cluster found in use
     */
    record Read(
            int nodes,
            Map<String, String> versions,
            @Nullable List<Queue> queues,
            @Nullable Set<String> administrators,
            @Nullable List<String> flagsOff,
            @Nullable List<Feature> inUse,
            Map<String, String> unread) {

        static final String NODES = "nodes";
        static final String QUEUES = "queues";
        static final String USERS = "users";
        static final String FLAGS = "feature flags";
        static final String FEATURES = "deprecated features";
    }

    record Result(List<SetupFinding> findings, List<SetupNotAssessed> notAssessed, Set<String> skipped) {}

    static Result evaluate(Read read) {
        List<SetupFinding> found = new ArrayList<>();
        List<SetupNotAssessed> not = new ArrayList<>();
        if (read.nodes() == 0) {
            unread(not, read, Read.NODES, TWO_NODES, VERSIONS_DIFFER);
        } else {
            nodes(read, found, not);
        }
        if (read.queues() == null) {
            unread(not, read, Read.QUEUES, ONE_COPY, QUORUM_TOO_SMALL, TRANSIENT);
        } else {
            transients(read.queues(), found);
            if (read.nodes() == 0) {
                unread(not, read, Read.NODES, ONE_COPY, QUORUM_TOO_SMALL);
            } else {
                copies(read.nodes(), read.queues(), found);
            }
        }
        if (read.administrators() == null) {
            unread(not, read, Read.USERS, GUEST);
        } else {
            guest(read.administrators(), found);
        }
        if (read.flagsOff() == null) {
            unread(not, read, Read.FLAGS, FLAGS_OFF, MNESIA);
        } else {
            flags(read.flagsOff(), found);
        }
        if (read.inUse() == null) {
            unread(not, read, Read.FEATURES, DEPRECATED);
        } else {
            // Found in the queue list with their names; one mistake is one finding.
            boolean named = read.queues() != null;
            deprecated(
                    read.inUse().stream()
                            .filter(f -> !named || !f.name().equals(TRANSIENT_QUEUES))
                            .toList(),
                    found);
        }
        return new Result(found, not, not.stream().map(SetupNotAssessed::code).collect(Collectors.toUnmodifiableSet()));
    }

    private static void nodes(Read read, List<SetupFinding> found, List<SetupNotAssessed> not) {
        if (read.nodes() == 2) {
            found.add(finding(
                    TWO_NODES,
                    SetupCategory.HIGH_AVAILABILITY,
                    SetupSeverity.WARNING,
                    "Two nodes cannot survive the loss of one",
                    "Quorum queues and streams need more than half of their members. With two, both must run.",
                    List.of(new Evidence(null, "nodes", "2")),
                    "Add a third node, and then a member of each quorum queue on it.",
                    "rabbitmq-queues grow <node> all",
                    List.of()));
        }
        if (Set.copyOf(read.versions().values()).size() > 1) {
            List<Evidence> evidence = new ArrayList<>();
            new TreeMap<>(read.versions())
                    .forEach((node, version) -> evidence.add(new Evidence(node, "version", version)));
            found.add(finding(
                    VERSIONS_DIFFER,
                    SetupCategory.CLUSTERING,
                    SetupSeverity.INFO,
                    "Nodes run different releases",
                    "Mixed releases are meant for the time of an upgrade. New features stay off until every node has the"
                            + " same.",
                    evidence,
                    "Finish the upgrade on the nodes with the older release.",
                    null,
                    List.of("This is expected during a rolling upgrade.")));
        } else if (read.versions().size() < read.nodes()) {
            // The node that is silent may be the one with the other release.
            not.add(new SetupNotAssessed(
                    VERSIONS_DIFFER, SetupChecks.CLUSTER, "Not every node runs and says its release."));
        }
    }

    private static void copies(int nodes, List<Queue> queues, List<SetupFinding> found) {
        List<Queue> single = nodes < QUORUM
                ? List.of()
                : queues.stream()
                        .filter(q -> q.type() == Type.CLASSIC && q.durable() && !q.exclusive() && q.copies() <= 1)
                        .toList();
        if (!single.isEmpty()) {
            found.add(finding(
                    ONE_COPY,
                    SetupCategory.HIGH_AVAILABILITY,
                    SetupSeverity.INFO,
                    counted(single.size(), "durable queue lives", "durable queues live") + " on one node",
                    "While that node is down the queue cannot be used. If its disk is lost, the messages are gone.",
                    named(single, "type", q -> "classic, 1 copy"),
                    "Make a quorum queue for messages you cannot lose. The type of a queue cannot be changed: declare a new"
                            + " one, move the messages and then the clients.",
                    null,
                    List.of(
                            "A classic queue is right where a pause while the node is down is acceptable.",
                            "Queues that a plugin declares follow its own setting, such as mqtt.durable_queue_type.")));
        }
        List<Queue> small = nodes < QUORUM
                ? List.of()
                : queues.stream()
                        .filter(q -> q.type() == Type.QUORUM && q.copies() > 0 && q.copies() < QUORUM)
                        .toList();
        if (!small.isEmpty()) {
            found.add(finding(
                    QUORUM_TOO_SMALL,
                    SetupCategory.HIGH_AVAILABILITY,
                    SetupSeverity.WARNING,
                    counted(small.size(), "quorum queue has", "quorum queues have") + " fewer than three members",
                    "With one or two members the queue stops when any node that holds it is down.",
                    named(small, "members", q -> String.valueOf(q.copies())),
                    "Add a member on another node, for each of these queues.",
                    "rabbitmq-queues add_member -p <vhost> <queue> <node>",
                    List.of()));
        }
    }

    private static void transients(List<Queue> queues, List<SetupFinding> found) {
        List<Queue> lost = queues.stream()
                .filter(q -> q.type() == Type.CLASSIC && !q.durable() && !q.exclusive())
                .toList();
        if (!lost.isEmpty()) {
            found.add(finding(
                    TRANSIENT,
                    SetupCategory.UPGRADE,
                    SetupSeverity.WARNING,
                    counted(lost.size(), "queue is", "queues are") + " neither durable nor exclusive",
                    "A restart of the node deletes them with their messages, and a later release no longer lets clients"
                            + " declare them.",
                    named(lost, "durable", q -> "false"),
                    "Declare them durable, or exclusive when one connection uses them.",
                    null,
                    List.of()));
        }
    }

    private static void guest(Set<String> administrators, List<SetupFinding> found) {
        if (administrators.contains("guest")) {
            found.add(finding(
                    GUEST,
                    SetupCategory.SECURITY,
                    SetupSeverity.INFO,
                    "The guest user is an administrator",
                    "Its name and first password are known to everyone. By default it can only sign in from the node itself.",
                    List.of(new Evidence(null, "guest", "administrator")),
                    "Make an administrator of your own, sign in with it, and then delete guest.",
                    "rabbitmqctl delete_user guest",
                    List.of(
                            "Applications, shovels and federation links that sign in as guest stop working. Look for them"
                                    + " under Connections first, and change this connection too if it is one.")));
        }
    }

    private static void flags(List<String> disabled, List<SetupFinding> found) {
        List<String> off =
                disabled.stream().filter(flag -> !flag.equals(KHEPRI)).sorted().toList();
        boolean mnesia = off.size() < disabled.size();
        if (mnesia) {
            found.add(finding(
                    MNESIA,
                    SetupCategory.UPGRADE,
                    SetupSeverity.INFO,
                    "The cluster keeps its metadata in Mnesia",
                    "RabbitMQ 4.3 and later keep it in Khepri only.",
                    List.of(new Evidence(KHEPRI, "state", "disabled")),
                    "Move it in a quiet hour, with every node running, and after you have tried it on a test cluster.",
                    "rabbitmqctl enable_feature_flag khepri_db",
                    List.of(
                            "This moves all metadata. Client operations can time out while it runs.",
                            "There is no way back.")));
        }
        if (!off.isEmpty()) {
            found.add(finding(
                    FLAGS_OFF,
                    SetupCategory.UPGRADE,
                    SetupSeverity.WARNING,
                    counted(off.size(), "stable feature flag is", "stable feature flags are") + " off",
                    "A later release needs them. A node that is upgraded before they are on does not start.",
                    limited(off.stream()
                            .map(flag -> new Evidence(flag, "state", "disabled"))
                            .toList()),
                    "Enable them when every node runs the same release and before the next upgrade.",
                    // "all" would move the metadata store as well.
                    mnesia
                            ? off.stream()
                                    .map(flag -> "rabbitmqctl enable_feature_flag " + flag)
                                    .collect(Collectors.joining("\n"))
                            : "rabbitmqctl enable_feature_flag all",
                    List.of("A feature flag cannot be turned off again.")));
        }
    }

    private static void deprecated(List<Feature> inUse, List<SetupFinding> found) {
        if (!inUse.isEmpty()) {
            String instead = inUse.stream()
                    .map(f -> INSTEAD.get(f.name()))
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining(" "));
            found.add(finding(
                    DEPRECATED,
                    SetupCategory.UPGRADE,
                    SetupSeverity.WARNING,
                    counted(inUse.size(), "feature in use goes", "features in use go") + " away",
                    "A later release restricts or removes what this cluster uses, and clients that rely on it fail then.",
                    limited(inUse.stream()
                            .sorted(Comparator.comparing(Feature::name))
                            .map(f -> new Evidence(f.name(), "phase", f.phase().replace('_', ' ')))
                            .toList()),
                    instead.isEmpty() ? "Replace them before the next upgrade." : instead,
                    null,
                    List.of("RabbitMQ does not notice every use.")));
        }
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

    private static List<Evidence> named(List<Queue> queues, String key, Function<Queue, String> value) {
        return limited(queues.stream()
                .sorted(Comparator.comparing(Queue::name))
                .map(q -> new Evidence(q.name(), key, value.apply(q)))
                .toList());
    }

    private static List<Evidence> limited(List<Evidence> all) {
        List<Evidence> shown = new ArrayList<>(all.subList(0, Math.min(NAMED, all.size())));
        if (all.size() > NAMED) {
            shown.add(new Evidence("and " + (all.size() - NAMED) + " more", "", ""));
        }
        return shown;
    }

    private static String counted(int n, String one, String many) {
        return String.format(Locale.ROOT, "%,d %s", n, n == 1 ? one : many);
    }

    private static void unread(List<SetupNotAssessed> not, Read read, String part, String... codes) {
        String reason = read.unread().getOrDefault(part, "The cluster's " + part + " could not be read.");
        for (String code : codes) {
            not.add(new SetupNotAssessed(code, SetupChecks.CLUSTER, reason));
        }
    }
}
