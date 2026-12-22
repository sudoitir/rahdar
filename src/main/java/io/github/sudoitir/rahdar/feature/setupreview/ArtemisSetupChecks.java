package io.github.sudoitir.rahdar.feature.setupreview;

import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNodes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Artemis: one batched POST for each manageable node, judged by {@link SetupRules} (ADR-0106). */
@Component
@RequiredArgsConstructor
class ArtemisSetupChecks implements SetupChecks {

    private static final String NO_URL = "Rahdar has no management URL for this node.";

    private final SetupReader reader;
    private final ArtemisNodes artemisNodes;
    private final ObjectMapper mapper;

    @Override
    public String system() {
        return ArtemisModule.SYSTEM;
    }

    @Override
    public List<String> codes() {
        return SetupRules.CODES;
    }

    @Override
    public Reviewed review(UUID clusterId, List<ClusterNode> nodes) {
        List<NodeRead> reads = new ArrayList<>();
        for (ClusterNode node : nodes) {
            boolean live = Boolean.TRUE.equals(node.getActive());
            reads.add(
                    node.getManagementUrl() == null
                            ? NodeRead.unreadable(
                                    node.getId(), node.getName(), node.getNativeNodeId(), live, false, NO_URL)
                            : reader.read(artemisNodes.on(clusterId, node.getId()), node));
        }
        SetupRules.Result result = SetupRules.evaluate(reads, mapper);
        return new Reviewed(
                reads.stream().map(ArtemisSetupChecks::node).toList(),
                result.findings(),
                result.notAssessed(),
                result.clusterEvaluated(),
                result.evaluated(),
                Set.of(),
                Set.of());
    }

    private static Node node(NodeRead read) {
        String unread = read.readable() ? null : read.manageable() ? read.unavailableReason() : NO_URL;
        return new Node(read.nodeId(), read.nodeName(), read.live(), unread);
    }
}
