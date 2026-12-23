package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.activemq.ActiveMqKinds;
import io.github.sudoitir.openbroker.model.NodeDescription;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.SetupCategory;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding.Evidence;
import io.github.sudoitir.rahdar.platform.clusters.SetupNotAssessed;
import io.github.sudoitir.rahdar.platform.clusters.SetupSeverity;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * ActiveMQ Classic: one read of each node's broker MBean, for whether it keeps messages, whether another node can take
 * over, and whether it takes clients without encryption. Its management interface tells little more of its configuration.
 */
@Component
@RequiredArgsConstructor
class ActiveMqSetupChecks implements SetupChecks {

    static final String NOT_PERSISTENT = "ACTIVEMQ_NOT_PERSISTENT";
    static final String NO_STANDBY = "ACTIVEMQ_NO_STANDBY";
    static final String PLAINTEXT = "ACTIVEMQ_PLAINTEXT_CONNECTOR";

    private static final List<String> CODES = List.of(NOT_PERSISTENT, NO_STANDBY, PLAINTEXT);

    private final BrokerGateway gateway;

    @Override
    public String system() {
        return ActiveMqModule.SYSTEM;
    }

    @Override
    public List<String> codes() {
        return CODES;
    }

    @Override
    public Reviewed review(UUID clusterId, List<ClusterNode> nodes) {
        Map<String, NodeDescription> read = new TreeMap<>();
        List<Node> reviewed = new ArrayList<>();
        Set<String> unread = new HashSet<>();
        for (ClusterNode node : nodes) {
            String failure = null;
            try {
                List<NodeDescription> described = gateway.cluster(clusterId)
                        .nodes()
                        .describe(Scope.node(BrokerGateway.idOf(node.getId())))
                        .orThrow();
                if (described.isEmpty()) {
                    failure = "The node did not describe itself.";
                } else {
                    read.put(node.getName(), described.getFirst());
                }
            } catch (BrokerException e) {
                failure = e.getMessage() == null ? e.status().name() : e.getMessage();
            }
            if (failure != null) {
                unread.add(node.getName());
            }
            reviewed.add(new Node(node.getId(), node.getName(), Boolean.TRUE.equals(node.getActive()), failure));
        }

        List<SetupFinding> found = new ArrayList<>();
        List<SetupNotAssessed> not = new ArrayList<>();
        Set<String> skipped = new HashSet<>();
        persistence(read, found);
        connectors(read, found);
        silentOn(ActiveMqKinds.PERSISTENT, NOT_PERSISTENT, read, skipped, not);
        silentOn(ActiveMqKinds.TRANSPORT_CONNECTORS, PLAINTEXT, read, skipped, not);
        if (unread.isEmpty()) {
            standbys(read, found);
        } else {
            // The node that is silent may be the one that stands by.
            skipped.add(NO_STANDBY);
            not.add(new SetupNotAssessed(NO_STANDBY, CLUSTER, "Not every node answered."));
        }
        return new Reviewed(reviewed, found, not, unread.isEmpty(), Set.of(CLUSTER), skipped, unread);
    }

    /** A node that does not say a fact is not a node without the mistake. */
    private static void silentOn(
            String fact,
            String code,
            Map<String, NodeDescription> nodes,
            Set<String> skipped,
            List<SetupNotAssessed> not) {
        List<String> silent = nodes.entrySet().stream()
                .filter(node -> node.getValue().attributes().raw(fact).isEmpty())
                .map(Map.Entry::getKey)
                .toList();
        if (!silent.isEmpty()) {
            skipped.add(code);
            not.add(new SetupNotAssessed(code, CLUSTER, "Not reported by " + String.join(", ", silent) + "."));
        }
    }

    private static void persistence(Map<String, NodeDescription> nodes, List<SetupFinding> found) {
        List<Evidence> evidence = new ArrayList<>();
        nodes.forEach((name, node) -> {
            if (node.attributes()
                    .raw(ActiveMqKinds.PERSISTENT)
                    .filter(Boolean.FALSE::equals)
                    .isPresent()) {
                evidence.add(new Evidence(name, "persistent", "false"));
            }
        });
        if (!evidence.isEmpty()) {
            found.add(finding(
                    NOT_PERSISTENT,
                    SetupCategory.DURABILITY,
                    SetupSeverity.CRITICAL,
                    "Messages are kept in memory only",
                    "A restart loses every message, also those that a producer sent as persistent.",
                    evidence,
                    "Turn persistence on in activemq.xml, with a KahaDB store, and restart the broker.",
                    "<broker persistent=\"true\">",
                    List.of("This can be on purpose for a broker that only passes messages on.")));
        }
    }

    private static void standbys(Map<String, NodeDescription> nodes, List<SetupFinding> found) {
        Map<String, List<String>> stores = new HashMap<>();
        nodes.forEach(
                (name, node) -> stores.computeIfAbsent(node.membership().group().orElse(name), k -> new ArrayList<>())
                        .add(name));
        List<Evidence> evidence = stores.values().stream()
                .filter(names -> names.size() == 1)
                .map(List::getFirst)
                .sorted()
                .map(name -> new Evidence(name, "standby", "none"))
                .toList();
        if (!evidence.isEmpty()) {
            found.add(finding(
                    NO_STANDBY,
                    SetupCategory.HIGH_AVAILABILITY,
                    SetupSeverity.WARNING,
                    evidence.size() == 1 ? "A broker has no standby" : evidence.size() + " brokers have no standby",
                    "While it is down its messages wait on its disk and nobody can read them.",
                    evidence,
                    "Start a second broker on the same shared store. It takes over when the first one stops.",
                    null,
                    List.of(
                            "A standby counts only when it is registered here with the broker whose store it shares.",
                            "In a network of brokers clients can go to another one, and the messages still wait.")));
        }
    }

    private static void connectors(Map<String, NodeDescription> nodes, List<SetupFinding> found) {
        List<Evidence> evidence = new ArrayList<>();
        nodes.forEach((name, node) -> node.attributes()
                .raw(ActiveMqKinds.TRANSPORT_CONNECTORS)
                .ifPresent(connectors -> new TreeMap<>((Map<?, ?>) connectors).forEach((connector, uri) -> {
                    if (!encrypted(String.valueOf(uri))) {
                        evidence.add(new Evidence(name, String.valueOf(connector), String.valueOf(uri)));
                    }
                })));
        if (!evidence.isEmpty()) {
            found.add(finding(
                    PLAINTEXT,
                    SetupCategory.SECURITY,
                    SetupSeverity.INFO,
                    "Some connectors take clients without TLS",
                    "Passwords and messages cross the network in clear.",
                    evidence,
                    "Use ssl, nio+ssl, amqp+ssl, mqtt+ssl, stomp+ssl or wss on connectors that can be reached from outside a"
                            + " trusted network.",
                    null,
                    List.of("A connector on a private network may be plain by design.")));
        }
    }

    /** Whether the scheme encrypts, such as {@code nio+ssl}; one inside the broker's own process needs not to. */
    static boolean encrypted(String uri) {
        int end = uri.indexOf("://");
        String scheme = (end < 0 ? uri : uri.substring(0, end)).toLowerCase(Locale.ROOT);
        return scheme.contains("ssl") || scheme.equals("wss") || scheme.equals("https") || scheme.equals("vm");
    }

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
                code, category, severity, CLUSTER, title, impact, evidence, recommendation, snippet, caveats, false);
    }
}
