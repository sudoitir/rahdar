package io.github.sudoitir.rahdar.system.kafka.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** What the Kafka namespace answers (ADR-0216). Every figure that is not known is absent with its reason, never zero. */
public final class KafkaViews {

    private KafkaViews() {}

    // ---- groups -------------------------------------------------------------------------------------------------

    public record GroupRow(
            @Schema(requiredMode = REQUIRED) String id,

            @Schema(requiredMode = REQUIRED, description = "classic, consumer, share, streams or unknown.")
            String type,

            @Schema(requiredMode = REQUIRED) String state,
            @Schema(requiredMode = REQUIRED) long members,

            @Schema(requiredMode = REQUIRED, description = "Total lag over the group's topics, an estimate.")
            Backlog lag,

            @Schema(nullable = true, description = "Why the group's offsets cannot be changed; absent when they can.")
            String readOnly) {}

    public record GroupPartitionLag(
            @Schema(requiredMode = REQUIRED) int partition,

            @Schema(nullable = true, description = "The group's committed (or start) offset; absent when it has none.")
            Long committed,

            @Schema(nullable = true, description = "The partition's end offset; absent when it could not be read.")
            Long end,

            @Schema(nullable = true, description = "Absent, with the reason, where the lag is not known.")
            Long lag,

            @Schema(nullable = true) String reason) {}

    public record GroupTopic(
            @Schema(requiredMode = REQUIRED) String topic,

            @Schema(requiredMode = REQUIRED, description = "The group has offsets on a topic that no longer exists.")
            boolean deleted,

            @Schema(requiredMode = REQUIRED, description = "Slowest first.")
            List<GroupPartitionLag> partitions) {}

    public record GroupMember(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String clientId,
            @Schema(requiredMode = REQUIRED) String host,

            @Schema(requiredMode = REQUIRED, description = "Partitions as topic-partition.")
            List<String> assignments) {}

    public record GroupDetail(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String type,
            @Schema(requiredMode = REQUIRED) String state,
            @Schema(nullable = true) String readOnly,
            @Schema(requiredMode = REQUIRED) List<GroupTopic> topics,
            @Schema(requiredMode = REQUIRED) List<GroupMember> members,
            @Schema(requiredMode = REQUIRED) Instant sampledAt,

            @JsonInclude(JsonInclude.Include.NON_EMPTY)
            @Schema(
                    description =
                            "Why the topics may be more than are listed. Absent when none is known to be left out.")
            List<ListGap> gaps) {}

    // ---- offsets ------------------------------------------------------------------------------------------------

    /** Where a reset moves a group: {@code to} is earliest, latest, time (an ISO-8601 instant), offset, or
     * offsets for one of its own per partition. */
    public record OffsetRequest(
            @Schema(description = "The topics to move; every topic of the group when absent.")
            List<String> topics,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"earliest", "latest", "time", "offset", "offsets"})
            String to,

            @Schema(description = "An ISO-8601 instant for time, an offset for offset.")
            String value,

            @Schema(description = "The preview's etag; required to reset.")
            String etag,

            @Schema(description = "For offsets: the offset of each partition to move, by topic and partition.")
            Map<String, Map<String, Long>> offsets) {

        public OffsetRequest(List<String> topics, String to, String value, String etag) {
            this(topics, to, value, etag, null);
        }
    }

    public record OffsetRow(
            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(nullable = true) Long current,

            @Schema(nullable = true, description = "Absent where the partition is refused.")
            Long next,

            @Schema(requiredMode = REQUIRED, description = "Records the group will no longer read.")
            long skipped,

            @Schema(requiredMode = REQUIRED, description = "Records the group will read again.")
            long reread,

            @Schema(nullable = true) String note,

            @Schema(
                    nullable = true,
                    description = "Why this partition cannot be moved, such as an offset out of range.")
            String refused) {}

    public record OffsetPreview(
            @Schema(requiredMode = REQUIRED) List<OffsetRow> partitions,

            @Schema(requiredMode = REQUIRED, description = "Active members, as client@host (id).")
            List<String> members,

            @Schema(nullable = true, description = "Why the reset is refused now: members, rebalancing, read-only.")
            String blocked,

            @Schema(requiredMode = REQUIRED) String etag) {}

    public record OffsetResult(
            @Schema(requiredMode = REQUIRED) List<OffsetRow> partitions,

            @Schema(requiredMode = REQUIRED, description = "Partitions moved.")
            long moved,

            @Schema(requiredMode = REQUIRED, description = "The topics whose offsets were moved.")
            List<String> movedTopics,

            @Schema(requiredMode = REQUIRED, description = "The topics left where they were; empty when all moved.")
            List<String> notMovedTopics,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The topics the cluster did not confirm: their offsets may have moved. Check before"
                            + " trying again.")
            List<String> unconfirmedTopics,

            @Schema(nullable = true, description = "Why the reset stopped part way; absent when every topic moved.")
            String failure) {}

    // ---- topic configuration ------------------------------------------------------------------------------------

    public enum ConfigSource {
        TOPIC,
        BROKER_DEFAULT,
        STATIC,
        DEFAULT
    }

    public record ConfigEntry(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(nullable = true, description = "Never sent for a sensitive setting.")
            String value,

            @Schema(requiredMode = REQUIRED) ConfigSource source,

            @Schema(nullable = true, description = "The value the setting falls back to.")
            String defaultValue,

            @Schema(requiredMode = REQUIRED) boolean readOnly,
            @Schema(requiredMode = REQUIRED) boolean sensitive,

            @Schema(nullable = true, description = "ms, bytes or the like, when the value is a quantity.")
            String unit) {}

    public record TopicConfig(
            @Schema(requiredMode = REQUIRED) boolean internal,

            @Schema(nullable = true, description = "Why every setting is read-only.")
            String readOnlyReason,

            @Schema(requiredMode = REQUIRED) List<ConfigEntry> entries) {}

    public record ConfigChangeRequest(
            @Schema(description = "Settings to override, by name.")
            Map<String, String> set,

            @Schema(description = "Overrides to remove, by name.")
            List<String> remove,

            @Schema(description = "The preview's etag; required to apply.")
            String etag) {}

    public record ConfigChangeRow(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String before,

            @Schema(nullable = true, description = "Absent when the override is removed.")
            String after,

            @Schema(nullable = true, description = "The value the setting falls back to, for a removal.")
            String fallback,

            @Schema(
                    nullable = true,
                    description = "Why the broker or a creation rule refuses the value; nothing is applied then.")
            String error) {}

    public record ConfigPreview(
            @Schema(requiredMode = REQUIRED) List<ConfigChangeRow> changes,
            @Schema(requiredMode = REQUIRED) boolean valid,
            @Schema(requiredMode = REQUIRED) String etag) {}

    public enum BrokerConfigSource {
        NODE,
        CLUSTER,
        STATIC,
        DEFAULT
    }

    public record BrokerConfigEntry(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String value,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Where the value is set: this broker, the cluster default, its file or built in.")
            BrokerConfigSource source,

            @Schema(requiredMode = REQUIRED, description = "Whether only a restart of the broker changes it.")
            boolean readOnly,

            @Schema(nullable = true, description = "ms, bytes or the like, when the value is a quantity.")
            String unit) {}

    public record BrokerConfig(
            @Schema(requiredMode = REQUIRED, description = "The broker id, or default for the cluster-wide default.")
            String broker,

            @Schema(requiredMode = REQUIRED) boolean clusterDefault,

            @Schema(requiredMode = REQUIRED, description = "Settings with a value; secrets are never listed.")
            List<BrokerConfigEntry> entries,

            @Schema(
                    nullable = true,
                    description = "Why the restart-only settings are not marked, when the cluster does not say.")
            String note) {}

    // ---- ACLs ---------------------------------------------------------------------------------------------------

    public record Acl(
            @Schema(
                    requiredMode = REQUIRED,
                    example = "User:app",
                    description = "Who the rule is for, as User:name. User:* is everybody.")
            String principal,

            @Schema(
                    requiredMode = REQUIRED,
                    example = "*",
                    description = "The address the client connects from, or * for any.")
            String host,

            @Schema(
                    requiredMode = REQUIRED,
                    example = "read",
                    description = "all, read, write, create, delete, alter, describe, cluster_action, describe_configs,"
                            + " alter_configs, idempotent_write, create_tokens, describe_tokens or"
                            + " two_phase_commit.")
            String operation,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"allow", "deny"},
                    description = "A deny wins over every allow.")
            String permission,

            @Schema(
                    requiredMode = REQUIRED,
                    example = "topic",
                    description = "topic, group, cluster, transactional_id, delegation_token or user.")
            String resourceType,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"literal", "prefixed"},
                    description = "Whether name is the whole name or how it starts.")
            String pattern,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The resource's name, or * with the literal pattern for every one. The cluster's is"
                            + " kafka-cluster.")
            String name) {}

    public record AclChangeRequest(
            @Schema(description = "ACLs to add.") List<Acl> add,
            @Schema(description = "ACLs to remove.") List<Acl> remove,

            @Schema(description = "The preview's etag; required to apply.")
            String etag) {}

    /** What a principal may do to one resource, before and after a change. */
    public record EffectiveAccess(
            @Schema(requiredMode = REQUIRED) String principal,
            @Schema(requiredMode = REQUIRED) String resourceType,
            @Schema(requiredMode = REQUIRED) String resource,
            @Schema(requiredMode = REQUIRED) List<String> before,
            @Schema(requiredMode = REQUIRED) List<String> after) {}

    public record AclPreview(
            @Schema(requiredMode = REQUIRED) List<EffectiveAccess> access,

            @Schema(requiredMode = REQUIRED, description = "In words, such as: User:app loses READ on topic orders.")
            List<String> losses,

            @Schema(requiredMode = REQUIRED, description = "Where a deny rule wins, and what is not evaluated.")
            List<String> notes,

            @Schema(requiredMode = REQUIRED) int added,
            @Schema(requiredMode = REQUIRED) int removed,
            @Schema(requiredMode = REQUIRED) String etag) {}

    /**
     * What an apply did to each ACL it was asked to add or remove, in the order it ran them. A change that stops
     * part way is `partial`: what was applied stays applied and the rest says why it was not.
     */
    public record AclResult(
            @Schema(requiredMode = REQUIRED) int added,
            @Schema(requiredMode = REQUIRED) int removed,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"applied", "partial"})
            String outcome,

            @Schema(requiredMode = REQUIRED) List<AclBindingResult> bindings) {}

    public record AclBindingResult(
            @Schema(requiredMode = REQUIRED) Acl acl,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"add", "remove"})
            String action,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"applied", "failed", "unknown", "not-attempted"},
                    description = "unknown: the cluster did not confirm it, so it may have been applied.")
            String outcome,

            @Schema(
                    nullable = true,
                    description = "Why it failed or is unknown, in the broker's words; never a secret.")
            String cause) {}

    // ---- transactions -------------------------------------------------------------------------------------------

    public record BlockedPartition(
            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) int partition) {}

    public record TransactionRow(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String state,
            @Schema(nullable = true) Instant startedAt,
            @Schema(requiredMode = REQUIRED) long timeoutMs,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Open past its timeout and the coordinator's cleanup: the coordinator aborts an open"
                                    + " transaction by itself within seconds of its timeout, so one still open has been missed.")
            boolean hanging,

            @Schema(requiredMode = REQUIRED) List<BlockedPartition> blocked) {}

    public record AbortPreview(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String state,
            @Schema(requiredMode = REQUIRED) List<BlockedPartition> released,

            @Schema(requiredMode = REQUIRED, description = "What the abort does, in words, naming the fenced producer.")
            String effect,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True only for an open transaction that has outlived its timeout; any other is"
                            + " refused, since aborting a live one would fence a producer that is working.")
            boolean abortable,

            @Schema(requiredMode = REQUIRED) String etag) {}

    /** A transaction open on a partition that the coordinator does not know: found on demand (KIP-664). */
    public record HangingTransaction(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "Its canonical id, such as"
                            + " kafka.hanging-transaction/orders/0/4711; what kafka_abort_transaction takes.")
            String id,

            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long producerId,
            @Schema(nullable = true) Long producerEpoch,
            @Schema(nullable = true) Long startOffset,

            @Schema(
                    nullable = true,
                    description = "Records after its start that a read-committed consumer cannot reach.")
            Long recordsHeldBack,

            @Schema(
                    nullable = true,
                    description = "Milliseconds since the timestamp of the producer's last record, which its"
                            + " application may have set.")
            Long ageMs,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "HANGING: the coordinator does not know it. MAY_BE_RUNNING: the account may not"
                            + " describe every transactional id, so it may still be running and is not aborted."
                            + " NOT_CHECKED: it could not be told whether every running transaction is listed, so it"
                            + " is not aborted either.")
            HangingVerdict verdict,

            @Schema(
                    nullable = true,
                    description = "Why it is not known to hang, and what to do about it. None for HANGING.")
            String reason) {}

    /** Whether a transaction found open on a partition is known to hang. */
    public enum HangingVerdict {
        HANGING,
        MAY_BE_RUNNING,
        NOT_CHECKED
    }

    public record HangingAbortPreview(
            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long producerId,

            @Schema(requiredMode = REQUIRED, description = "What the abort does, naming the fenced producer.")
            String effect,

            @Schema(requiredMode = REQUIRED) long recordsHeldBack,
            @Schema(requiredMode = REQUIRED) String etag) {}

    /** Names one hanging transaction, with the preview's etag to abort it. */
    public record HangingAbortRequest(
            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long producerId,

            @Schema(description = "The preview's etag; required to abort.")
            String etag) {}

    public record HangingAbortResult(
            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long producerId,

            @Schema(requiredMode = REQUIRED, description = "False where it had closed already.")
            boolean aborted) {}

    public record AbortRequest(
            @Schema(description = "The preview's etag; required to abort.")
            String etag) {}

    public record AbortResult(
            @Schema(requiredMode = REQUIRED) String id,

            @Schema(requiredMode = REQUIRED, description = "False where it had ended already.")
            boolean aborted) {}
}
