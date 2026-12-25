package io.github.sudoitir.rahdar.system.kafka.mcp;

import io.github.sudoitir.rahdar.kernel.plugin.McpToolDef;
import io.github.sudoitir.rahdar.kernel.plugin.McpToolDef.Param;
import io.github.sudoitir.rahdar.kernel.plugin.McpToolDef.Posture;
import io.github.sudoitir.rahdar.system.kafka.KafkaModule;
import java.util.List;

/**
 * The catalogue entries of the Kafka tools (ADR-0054, ADR-0207): what each does and the detail its schema leaves out,
 * such as the values {@code to} accepts. Each exists for Kafka clusters only.
 */
public final class KafkaMcpToolDefs {

    private static final String ETAG =
            "From the preview of this exact change. If the cluster changed since, the call is refused as stale:"
                    + " preview again.";

    private static final String CONFIRM = "confirm";

    private static final String CONFIRM_GROUP = "A real run needs confirm equal to the group's name.";

    private static final String TOPIC = "topic";

    private static final String PARTITIONS = "partitions";

    private static final String DRY_RUN = "dryRun";

    private static final String TOPIC_NAME = "The topic name.";

    private static final String CONFIRM_TOPIC = "A real run needs confirm equal to the topic name.";

    private static final String CURSOR = "cursor";

    private static final String SUBJECT = "subject";

    private static final String NAME = "name";

    public static final List<McpToolDef> ALL = List.of(
            read(
                    "kafka_list_groups",
                    "A page of a Kafka cluster's consumer and share groups with their state and lag.",
                    Param.values("type", List.of("consumer", "share"), "Omit for both."),
                    Param.note("state", "A group state, such as stable, empty or rebalancing."),
                    Param.note("q", "Part of the group's name."),
                    Param.note(CURSOR, "The next value of the previous page; absent for the first.")),
            read(
                    "kafka_describe_group",
                    "One group's members, assignments, topics and per-partition lag.",
                    Param.note("group", "The group's id, as kafka_list_groups returns it.")),
            read(
                    "kafka_preview_offset_reset",
                    "What moving a group's offsets would do, per partition, and the etag a reset needs.",
                    Param.values(
                            "to",
                            List.of("earliest", "latest", "time", "offset"),
                            "time takes an ISO-8601 instant in value, offset takes an offset."),
                    Param.note("topics", "Comma-separated topics; omit for every topic of the group."),
                    Param.note(
                            "blocked",
                            "A group with members, or one that is rebalancing, is refused: the answer says why.")),
            mutate(
                    "kafka_reset_offsets",
                    "Move an empty group's offsets to earliest, latest, a time or an offset.",
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, CONFIRM_GROUP + " Records the group skips are not deleted."),
                    Param.note(
                            "to", "As kafka_preview_offset_reset; send the same to, value and topics as the preview.")),
            read(
                    "kafka_topic_config",
                    "A topic's settings with their source and default, and whether they can be changed.",
                    Param.note(TOPIC, "The topic's name.")),
            mutate(
                    "kafka_set_topic_config",
                    "Set or remove a topic's settings.",
                    Param.shape(
                            "set", "{ \"<setting>\": \"<value>\" }", "Overrides to set, by the broker's setting name."),
                    Param.note("remove", "Comma-separated overrides to remove; the setting falls back."),
                    Param.note(
                            DRY_RUN, McpToolDef.DRY_RUN + " The preview carries the etag and the broker's validation."),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, "A real run needs confirm equal to the topic's name.")),
            read(
                    "kafka_list_acls",
                    "A page of a Kafka cluster's ACLs, filtered by principal or resource.",
                    Param.note("principal", "Such as User:app."),
                    Param.note("resource", "Such as topic:orders.")),
            mutate(
                    "kafka_change_acls",
                    "Add and remove a Kafka cluster's ACLs. Previews by default and shows who gains and loses access.",
                    Param.shape(
                            "add",
                            "[ { \"principal\": \"User:app\", \"host\": \"*\", \"operation\": \"read\","
                                    + " \"permission\": \"allow\", \"resourceType\": \"topic\","
                                    + " \"pattern\": \"literal\", \"name\": \"orders\" } ]",
                            "ACLs to add."),
                    Param.shape("remove", "As add.", "ACLs to remove."),
                    Param.note(
                            DRY_RUN, McpToolDef.DRY_RUN + " The preview carries the etag and the access that changes."),
                    Param.note("etag", ETAG),
                    Param.note(
                            CONFIRM,
                            "A real run needs confirm equal to acls. A change is held for approval where a policy says so.")),
            read(
                    "kafka_list_quotas",
                    "A Kafka cluster's client quotas: who is limited, by user, client id or IP, and to what.",
                    Param.values("type", List.of("user", "client-id", "ip"), "Omit for every type."),
                    Param.note("name", "A user, client id or IP name; needs type.")),
            mutate(
                    "kafka_set_quota",
                    "Set or remove client quota limits. Previews by default and says who is throttled differently.",
                    Param.shape(
                            "entity",
                            "[ { \"type\": \"user\", \"name\": \"app\" }, { \"type\": \"client-id\" } ]",
                            "One or two parts: user, client-id or ip. A part without a name is the default of its type;"
                                    + " an ip part stands alone."),
                    Param.shape(
                            "set",
                            "{ \"producer_byte_rate\": 1048576 }",
                            "Limits to set, by Kafka's name: producer_byte_rate, consumer_byte_rate,"
                                    + " request_percentage, controller_mutation_rate, connection_creation_rate."),
                    Param.note("remove", "Comma-separated limits to remove."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN + " The preview carries the etag and who is affected."),
                    Param.note("etag", ETAG),
                    Param.note(
                            CONFIRM,
                            "A real run needs confirm equal to the entity's label as the preview words it, such as"
                                    + " user app. A change is held for approval where a policy says so.")),
            read(
                    "kafka_list_connectors",
                    "A Kafka cluster's Connect connectors, failed ones first, with state and task counts.",
                    Param.note("state", "A connector state, such as failed, running or paused."),
                    Param.note("q", "Part of the connector's name."),
                    Param.note("limit", "At most this many; default 200, most 500.")),
            read(
                    "kafka_describe_connector",
                    "One connector: tasks, failure traces, settings with secrets masked, and its topics.",
                    Param.note(NAME, "The connector's name, as kafka_list_connectors returns it.")),
            mutate(
                    "kafka_change_connector",
                    "Create, change or delete a Connect connector. Previews by default and says what restarts.",
                    Param.values("action", List.of("create", "update", "delete"), "What to do."),
                    Param.note(NAME, "The connector's name."),
                    Param.shape(
                            "config",
                            "{ \"connector.class\": \"...\", \"topics\": \"orders\" }",
                            "With create: all the settings, secrets included. Secrets are masked in every answer."),
                    Param.shape(
                            "set",
                            "{ \"tasks.max\": \"4\" }",
                            "With update: settings to set. A hidden value left out, or sent as it was read, is kept."),
                    Param.note("remove", "With update: comma-separated settings to remove."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN + " The preview carries the etag."),
                    Param.note("etag", ETAG),
                    Param.note(
                            CONFIRM,
                            "A real run needs confirm equal to the connector's name. The change is held for"
                                    + " approval where a policy says so.")),
            mutate(
                    "kafka_control_connector",
                    "Pause, resume or restart a Connect connector.",
                    Param.note(NAME, "The connector's name."),
                    Param.values("action", List.of("pause", "resume", "restart"), "What to do."),
                    Param.note("includeTasks", "With restart: restart its tasks too."),
                    Param.note("onlyFailed", "With restart: only the failed connector or tasks."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, "A real run needs confirm equal to the connector's name.")),
            read(
                    "kafka_list_transactions",
                    "A Kafka cluster's open transactional ids, and with hangingOnly the hanging transactions on its"
                            + " partitions.",
                    Param.note(
                            "hangingOnly",
                            "The coordinator aborts an open transaction by itself within seconds of its timeout, so"
                                    + " an open one is information. This asks for the ones that are a problem: the open"
                                    + " ones it has missed, and the hanging transactions found on the partitions"
                                    + " (open there, unknown to the coordinator, holding readers back). Finding them"
                                    + " reads every partition in scope."),
                    Param.note(TOPIC, "With hangingOnly, only this topic's partitions.")),
            mutate(
                    "kafka_abort_transaction",
                    "Abort a transaction or a hanging transaction, fencing its producer.",
                    Param.note(
                            "transactionalId",
                            "From kafka_list_transactions: a transactional id the coordinator has missed, or the id of"
                                    + " a hanging transaction, such as kafka.hanging-transaction/orders/0/4711."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN + " The preview names what the abort releases."),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, "A real run needs confirm equal to the transactional id.")),
            mutate(
                    "kafka_create_topic",
                    "Create a topic. Previews first and creates nothing until confirmed.",
                    Param.note(TOPIC, TOPIC_NAME),
                    Param.note(
                            "settings",
                            "JSON of cleanup.policy, retention.ms, retention.bytes, max.message.bytes, min.insync.replicas."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, CONFIRM_TOPIC)),
            mutate(
                    "kafka_delete_topic",
                    "Delete a topic after a preview that names groups and the record estimate.",
                    Param.note(TOPIC, TOPIC_NAME),
                    Param.note("fingerprint", "The preview's fingerprint of groups and the estimate."),
                    Param.note("override", "Pass true only to pass the bulk safety cap. The override is audited."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, CONFIRM_TOPIC)),
            mutate(
                    "kafka_increase_partitions",
                    "Raise a topic's partition count. A lower count is refused.",
                    Param.note(TOPIC, TOPIC_NAME),
                    Param.note(PARTITIONS, "The new count, higher than the current one."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, CONFIRM_TOPIC)),
            mutate(
                    "kafka_delete_group",
                    "Delete an empty group. A group with members is refused and its members stay.",
                    Param.note("group", "The group id."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, CONFIRM_GROUP)),
            read(
                    "kafka_list_partitions",
                    "One page of a topic's partitions, in replica order, with who leads and how many bytes.",
                    Param.note(TOPIC, TOPIC_NAME),
                    Param.note(CURSOR, "The next value of the previous page.")),
            read(
                    "kafka_list_replication",
                    "Partitions that are under-replicated, offline, or not led by their first replica.",
                    Param.note(TOPIC, "Limit the page to this topic. Omit for the cluster.")),
            read(
                    "kafka_suggest_replicas",
                    "A suggestion that keeps every current replica and adds one broker per missing rack. It moves nothing.",
                    Param.note(TOPIC, TOPIC_NAME),
                    Param.note("partition", "The partition number.")),
            read(
                    "kafka_preview_preferred_election",
                    "What electing the preferred leader would change. An empty list is refused and nothing is sent.",
                    Param.note(PARTITIONS, "topic:partition entries separated by commas, such as orders:0,orders:1.")),
            mutate(
                    "kafka_elect_preferred",
                    "Elect the preferred leader of the named partitions. There is no unclean election.",
                    Param.note(PARTITIONS, "The same topic:partition list as the preview."),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, "A real run needs confirm equal to the partitions list.")),
            read(
                    "kafka_preview_reassign",
                    "What a replica move would copy. A missing throttle or a factor below min.insync.replicas is refused.",
                    Param.note(TOPIC, TOPIC_NAME),
                    Param.note("replicas", "Broker numbers in the new order, separated by commas."),
                    Param.note("throttleBytesPerSecond", "Required. A positive number of bytes per second.")),
            mutate(
                    "kafka_reassign",
                    "Move one partition's replicas at the preview's throttle.",
                    Param.note(TOPIC, TOPIC_NAME),
                    Param.note("replicas", "The same broker list as the preview."),
                    Param.note("throttleBytesPerSecond", "The same positive throttle as the preview."),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, "A real run needs confirm equal to topic-partition, such as orders-0.")),
            read("kafka_list_reassignments", "In-progress replica moves, and which of them this product started."),
            read(
                    "kafka_preview_cancel_reassignment",
                    "The replicas a cancel would leave. Sends nothing.",
                    Param.note(PARTITIONS, "topic:partition entries separated by commas.")),
            mutate(
                    "kafka_cancel_reassignment",
                    "Cancel named in-progress replica moves. A move this product did not start keeps its throttle.",
                    Param.note(PARTITIONS, "The same topic:partition list as the preview."),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, "A real run needs confirm equal to the partitions list.")),
            read(
                    "kafka_schema_subjects",
                    "A page of a Kafka cluster's schema subjects.",
                    Param.note(CURSOR, "The next value of the previous page; absent for the first."),
                    Param.note("q", "Part of the subject's name.")),
            read(
                    "kafka_schema_subject",
                    "One subject's versions, schema text and compatibility. A soft-deleted version stays listed.",
                    Param.note(SUBJECT, "The subject's name.")),
            mutate(
                    "kafka_register_schema",
                    "Register a schema under a subject. Previews by default; a real run needs the etag.",
                    Param.note(SUBJECT, "The subject name."),
                    Param.note("type", "AVRO, PROTOBUF or JSON."),
                    Param.note("schema", "The schema text."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, "A real run needs confirm equal to the subject name.")),
            mutate(
                    "kafka_set_schema_compatibility",
                    "Set a subject's compatibility, or the registry default when subject is omitted.",
                    Param.note(SUBJECT, "The subject. Omit to set the registry default."),
                    Param.note(
                            "level",
                            "BACKWARD, BACKWARD_TRANSITIVE, FORWARD, FORWARD_TRANSITIVE, FULL, FULL_TRANSITIVE or NONE."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, "A real run needs confirm equal to the subject, or 'default'.")),
            mutate(
                    "kafka_delete_subject",
                    "Delete a subject. permanent soft-deletes and then deletes the schema, which cannot be restored.",
                    Param.note(SUBJECT, "The subject name."),
                    Param.note("permanent", "True soft-deletes and then deletes the schema. False soft-deletes only."),
                    Param.note(
                            DRY_RUN, McpToolDef.DRY_RUN + " A permanent preview says the schemas cannot be restored."),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, "A real run needs confirm equal to the subject name.")),
            mutate(
                    "kafka_set_schema_binding",
                    "Bind a topic side to a serde this installation runs. A class name is refused.",
                    Param.note(TOPIC, TOPIC_NAME),
                    Param.note("side", "key or value."),
                    Param.note("serde", "avro, protobuf or json. Never a class name."),
                    Param.note(DRY_RUN, McpToolDef.DRY_RUN),
                    Param.note("etag", ETAG),
                    Param.note(CONFIRM, CONFIRM_TOPIC)));

    private KafkaMcpToolDefs() {}

    private static McpToolDef read(String name, String summary, Param... params) {
        return new McpToolDef(name, Posture.READ, summary, List.of(params)).forSystem(KafkaModule.SYSTEM);
    }

    private static McpToolDef mutate(String name, String summary, Param... params) {
        return new McpToolDef(name, Posture.MUTATE, summary, List.of(params)).forSystem(KafkaModule.SYSTEM);
    }
}
