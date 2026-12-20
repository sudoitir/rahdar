package io.github.sudoitir.rahdar.system.activemq;

import io.github.sudoitir.rahdar.platform.broker.NodeDirectory.KnownNode;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * What the nodes of one shared message store have in common: the OpenWire addresses of the store's nodes. A Classic
 * broker has no node id that two nodes of one store hold in common, so this stands for it: it is every stored node's
 * native id, and the key the evaluator groups the store's nodes by. A node with a store of its own is its own group.
 */
final class ActiveMqPairKey {

    /** The group of a cluster registered before stores were named: every node of it shares one store. */
    static final String GROUP = "shared-store";

    /** The group of two or more nodes that share one store. */
    static final String STORE = "store";

    /** A node with a store of its own. */
    static final String NODE = "node";

    private ActiveMqPairKey() {}

    /** The declared OpenWire addresses in one form, sorted and joined: also the cluster's registered identity. */
    static String addresses(Collection<String> openwireUrls) {
        return openwireUrls.stream()
                .map(url -> url.strip().toLowerCase(Locale.ROOT))
                .sorted()
                .collect(Collectors.joining(","));
    }

    static String of(String group, Collection<String> openwireUrls) {
        return group + "@" + addresses(openwireUrls);
    }

    /** Whether a stored native id names a group of nodes that share a store, in either form. */
    static boolean isGroup(String nativeId) {
        return nativeId != null && (nativeId.startsWith(STORE + "@") || nativeId.startsWith(GROUP + "@"));
    }

    /** The declared nodes that share a store, by the store group they name; a node on its own is not listed. */
    static Map<String, List<ActiveMqNode>> declaredGroups(List<ActiveMqNode> nodes) {
        Map<String, List<ActiveMqNode>> groups = new LinkedHashMap<>();
        for (ActiveMqNode node : nodes) {
            if (node.storeGroup() != null && !node.storeGroup().isBlank()) {
                groups.computeIfAbsent(node.storeGroup().strip(), name -> new ArrayList<>())
                        .add(node);
            }
        }
        return groups;
    }

    /** Each declared node's native id: the store's key for a node that shares one, else its own address. */
    static Map<String, String> nativeIds(List<ActiveMqNode> nodes) {
        Map<String, String> ids = new LinkedHashMap<>();
        declaredGroups(nodes).values().forEach(group -> {
            String key = of(STORE, group.stream().map(ActiveMqNode::openwireUrl).toList());
            group.forEach(node -> ids.put(node.name(), key));
        });
        for (ActiveMqNode node : nodes) {
            ids.computeIfAbsent(node.name(), name -> of(NODE, List.of(node.openwireUrl())));
        }
        return ids;
    }

    /** The stored nodes that share a store, by the native id they hold in common: nodes alone are not listed. */
    static Map<String, List<KnownNode>> storedGroups(Collection<KnownNode> nodes) {
        Map<String, List<KnownNode>> groups = new LinkedHashMap<>();
        for (KnownNode node : nodes) {
            if (isGroup(node.nativeNodeId())) {
                groups.computeIfAbsent(node.nativeNodeId(), id -> new ArrayList<>())
                        .add(node);
            }
        }
        groups.values().removeIf(group -> group.size() < 2);
        return groups;
    }
}
