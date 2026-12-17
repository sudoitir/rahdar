package io.github.sudoitir.rahdar.system.activemq;

import java.util.Collection;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * What the nodes of one declared shared-store pair share: the driver's group name and the pair's OpenWire addresses. A
 * Classic broker has no node id that two nodes of one store hold in common, so this stands for it: it is every stored
 * node's native id, and the key the evaluator groups the pair by.
 */
final class ActiveMqPairKey {

    /** The group the driver names every declared node's membership with, used when a node did not say. */
    static final String GROUP = "shared-store";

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
}
