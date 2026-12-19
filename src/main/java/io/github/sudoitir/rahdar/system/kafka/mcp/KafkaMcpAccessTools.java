package io.github.sudoitir.rahdar.system.kafka.mcp;

import static io.github.sudoitir.rahdar.system.kafka.mcp.KafkaMcpActionTools.guard;

import io.github.sudoitir.rahdar.platform.mcp.McpArgs;
import io.github.sudoitir.rahdar.platform.mcp.McpErrors;
import io.github.sudoitir.rahdar.system.kafka.KafkaAclChanges;
import io.github.sudoitir.rahdar.system.kafka.KafkaAcls;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotaChanges;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotas;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.EntityPart;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclChangeRequest;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * The tools that change who may use a Kafka cluster and how much (ADR-0265). Each calls the service the REST layer
 * calls, so its permission check, its approval gate and its audit row are the existing ones. A change carries the
 * {@code etag} of the preview it was made from and a {@code confirm} word.
 */
@Component
@RequiredArgsConstructor
public class KafkaMcpAccessTools {

    /** What {@code confirm} must equal to apply an ACL change. */
    static final String ACLS = "acls";

    private static final String CLUSTER_ID = "clusterId";

    private final KafkaAcls acls;
    private final KafkaAclChanges aclChanges;
    private final KafkaQuotas quotas;
    private final KafkaQuotaChanges quotaChanges;

    @McpTool(
            name = "kafka_change_acls",
            description = "Add and remove a Kafka cluster's ACLs. Previews by default; a real run needs the etag and"
                    + " is held for approval.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = false,
                            // A removed allow or an added deny cuts clients off.
                            destructiveHint = true,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult kafkaChangeAcls(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = false) String add,
            @McpToolParam(required = false) String remove,
            @McpToolParam(required = false) String etag,
            @McpToolParam(required = false) Boolean dryRun,
            @McpToolParam(required = false) String confirm) {
        UUID id = McpArgs.uuid(CLUSTER_ID, clusterId);
        boolean dry = McpArgs.flag(dryRun, true);
        AclChangeRequest request =
                new AclChangeRequest(aclList("add", add), aclList("remove", remove), dry ? null : etag);
        if (!dry) {
            McpArgs.required("etag", etag);
            McpArgs.confirm(ACLS, confirm);
        }
        return guard(() -> dry ? acls.preview(id, request) : aclChanges.apply(id, request));
    }

    @McpTool(
            name = "kafka_list_quotas",
            description = "A Kafka cluster's client quotas, by user, client id or IP.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = true,
                            destructiveHint = false,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult kafkaListQuotas(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = false) String type,
            @McpToolParam(required = false) String name) {
        UUID id = McpArgs.uuid(CLUSTER_ID, clusterId);
        return McpErrors.guard(() -> quotas.list(id, type, name));
    }

    @McpTool(
            name = "kafka_set_quota",
            description = "Set or remove client quota limits. Previews by default; a real run needs the etag and is"
                    + " held for approval.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = false,
                            // A lower or removed limit changes what every client of the entity gets.
                            destructiveHint = true,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult kafkaSetQuota(
            @McpToolParam(required = true) String clusterId,
            @McpToolParam(required = true) String entity,
            @McpToolParam(required = false) String set,
            @McpToolParam(required = false) String remove,
            @McpToolParam(required = false) String etag,
            @McpToolParam(required = false) Boolean dryRun,
            @McpToolParam(required = false) String confirm) {
        UUID id = McpArgs.uuid(CLUSTER_ID, clusterId);
        McpArgs.required("entity", entity);
        boolean dry = McpArgs.flag(dryRun, true);
        List<EntityPart> parts = List.of(McpErrors.parse("entity", entity, EntityPart[].class));
        Map<String, Double> limits = set == null || set.isBlank() ? Map.of() : numbers(set);
        List<String> removals = KafkaMcpReadTools.topicList(remove);
        QuotaChangeRequest request = new QuotaChangeRequest(parts, limits, removals, dry ? null : etag);
        if (!dry) {
            McpArgs.required("etag", etag);
            McpArgs.confirm(KafkaQuotas.label(parts), confirm);
        }
        return guard(() -> dry ? quotas.preview(id, request) : quotaChanges.apply(id, request));
    }

    private static Map<String, Double> numbers(String set) {
        Map<String, Object> parsed = McpErrors.parse("set", set, Map.class);
        Map<String, Double> out = new LinkedHashMap<>();
        parsed.forEach((key, value) -> {
            if (!(value instanceof Number number)) {
                throw McpErrors.invalidParams("The limit " + key + " is a number.");
            }
            out.put(key, number.doubleValue());
        });
        return out;
    }

    /** A JSON array of ACLs; empty when none. */
    private static List<Acl> aclList(String field, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        return List.of(McpErrors.parse(field, json, Acl[].class));
    }
}
