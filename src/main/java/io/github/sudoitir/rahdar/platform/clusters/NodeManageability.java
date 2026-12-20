package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import lombok.RequiredArgsConstructor;
import org.mapstruct.Named;
import org.springframework.stereotype.Component;

/** Whether Rahdar can act on a node: decided by what the node's system needs, not by a management URL alone. */
@Component
@RequiredArgsConstructor
class NodeManageability {

    static final String NAME = "manageable";

    private final BrokerSystems systems;

    @Named(NAME)
    boolean manageable(ClusterNode node) {
        return systems.canManage(node.getClusterId(), node.getManagementUrl());
    }
}
