package io.github.sudoitir.rahdar.feature.transfer;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.McpToolDef;
import io.github.sudoitir.rahdar.kernel.plugin.TopicDef;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import java.util.List;

/** Cross-broker message transfer. Module descriptor (ADR-0070, ADR-0097). */
public final class TransferModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("transfer")
            .title("Message transfer")
            .kind(FeatureDescriptor.Kind.FEATURE)
            .require("messages")
            .settingKey(TransferSettings.BATCH_SIZE)
            .settingKey(TransferSettings.MESSAGES_PER_SECOND)
            .settingKey(TransferSettings.MAX_CONCURRENT_RUNS)
            .settingKey(TransferSettings.CAPACITY_THRESHOLD_PERCENT)
            .settingKey(TransferSettings.CAPACITY_WAIT)
            .apiPrefix("/api/v1/clusters/{clusterId}/transfers")
            .mcpTool(new McpToolDef(
                    "copy_records",
                    McpToolDef.Posture.MUTATE,
                    "Preview copying records of a topic to another topic, or re-driving a dead-letter topic; run it"
                            + " with the preview's planHash. Removes nothing.",
                    List.of(
                            McpToolDef.Param.note("topic", "The topic's id from list_resources."),
                            McpToolDef.Param.note(
                                    "selection",
                                    "JSON: {ids:[{partition,offset}]} or {range:{partition,fromOffset,untilOffset}}."),
                            McpToolDef.Param.note("targetClusterId", "Default: the same cluster."),
                            McpToolDef.Param.note("targetTopic", "Absent for a re-drive: each record's origin."),
                            McpToolDef.Param.note("purpose", "COPY (default) or REDRIVE."),
                            McpToolDef.Param.note("dryRun", McpToolDef.DRY_RUN),
                            McpToolDef.Param.note("planHash", "From the dry run, to run it."))))
            .streamTopic(TopicDef.data(TransferRunner.TOPIC, Permissions.SUBSCRIPTION_READ))
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.TRANSFERS,
                    "Transfers",
                    "messaging",
                    ClusterFeatureDef.anyOf(
                            ClusterFeatureDef.verb("move-messages"), ClusterFeatureDef.verb("copy-messages"))))
            // A queue transfer lands its messages on a queue of the target; a system that cannot take them
            // (a topic is copied to with a log copy, not a queue transfer) is not offered as a target.
            .clusterFeature(ClusterFeatureDef.read(
                    ClusterFeatureIds.TRANSFERS_TO_QUEUES,
                    "Transfers to queues",
                    "messaging",
                    ClusterFeatureDef.extension("queue-transfers")))
            .build();

    private TransferModule() {}
}
