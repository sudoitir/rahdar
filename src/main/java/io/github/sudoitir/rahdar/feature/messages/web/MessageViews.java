package io.github.sudoitir.rahdar.feature.messages.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.sudoitir.rahdar.kernel.core.DecodedRecordView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.platform.governance.GovernanceViews.RedactionView;
import io.github.sudoitir.rahdar.platform.governance.GovernanceViews.WithheldView;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The Phase 3 message API (ADR-0021). Message I/O is Jolokia-only: bodies are
 * carried as text and the broker truncates oversized values, disclosed per
 * message via {@code bodyTruncated} + {@code observedLimitBytes}. Every header,
 * property and body value is governed by the content policy (ADR-0075): a
 * sensitive value is its marker unless the caller holds clear access, and
 * {@code redactions} / {@code withheld} say which values those are.
 *
 * <p>{@code @Schema} on every component so the generated OpenAPI document (and
 * the frontend's {@code schema.d.ts}) declares requiredness and nullability
 * honestly (ADR-0019): required unless marked {@code nullable = true}.
 */
public final class MessageViews {

    private MessageViews() {}

    /** One row in the message grid. */
    public record MessageSummaryView(
            @Schema(requiredMode = REQUIRED, description = "The message's position on its node, opaque.")
            String position,

            @Schema(nullable = true, description = "Null on a record of a partitioned log, which has no such field.")
            Integer type,

            @Schema(nullable = true, description = "Null on a record of a partitioned log, which has no such field.")
            Boolean durable,

            @Schema(nullable = true, description = "Null on a record of a partitioned log, which has no such field.")
            Integer priority,

            @Schema(
                    nullable = true,
                    description = "When the producer stamped it, epoch milliseconds; null when it carries no time.")
            Long timestamp,

            @Schema(nullable = true, description = "Null on a record of a partitioned log, which has no such field.")
            Long expiration,

            @Schema(requiredMode = REQUIRED) long size,
            @Schema(nullable = true) String groupId,
            @Schema(nullable = true) String correlationId,
            @Schema(nullable = true) String bodyPreview,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "Whether bodyPreview is only the start of the body: the list cut it, or the broker did.")
            boolean bodyTruncated,

            @Schema(requiredMode = REQUIRED) int propertyCount,
            @Schema(requiredMode = REQUIRED) List<RedactionView> redactions,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "A log record with no value: it deletes its key on compaction. Never true on a queue.")
            boolean tombstone,

            @Schema(nullable = true, description = "A log record's key as text, or base64 when it is not text.")
            String key,

            @Schema(
                    nullable = true,
                    allowableValues = {"TEXT", "BASE64"},
                    description = "How key is written; null with no key.")
            String keyEncoding,

            @Schema(
                    nullable = true,
                    description = "The partition this record was read from. Null on a queue, which has none.")
            Integer partition,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "How many headers a log record carries, not counting the driver's own fields."
                            + " Always 0 on a queue, whose properties are counted in propertyCount.")
            int headerCount,

            @Schema(
                    nullable = true,
                    description = "A log record's headers, governed as in the detail. Null on a queue.")
            List<HeaderView> headers,

            @Schema(
                    nullable = true,
                    description = "A log record's value decoded with the topic's binding, or why it did not, as in the"
                            + " detail. Null on a queue.")
            DecodedRecordView decoded,

            @Schema(
                    nullable = true,
                    description = "A log record's key decoded with the topic's key binding, or why it did not. Null on"
                            + " a queue.")
            DecodedRecordView decodedKey) {}

    /**
     * A record that arrived while following a log: the browse row, and what only the detail has. The row carries the
     * key, the partition and the position; {@code decoded} and {@code decodedKey} are the schema decoding of the value
     * and the key, or why there is none.
     */
    public record LogTailRecordView(
            @Schema(requiredMode = REQUIRED) MessageSummaryView row,
            @Schema(requiredMode = REQUIRED) List<HeaderView> headers,
            @Schema(nullable = true) DecodedRecordView decoded,
            @Schema(nullable = true) DecodedRecordView decodedKey) {}

    /** Records between {@code from} and {@code to} (inclusive) were removed by retention or compaction before they were read. */
    public record LogTailGapView(
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long from,
            @Schema(requiredMode = REQUIRED) long to,
            @Schema(requiredMode = REQUIRED) long lost) {}

    /** A partition has more new records than one poll reads; {@code lag} is how many wait. */
    public record LogTailBehindView(
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long lag) {}

    /** A partition that was behind has read everything that is there. */
    public record LogTailCaughtUpView(
            @Schema(requiredMode = REQUIRED) int partition) {}

    /** The reference a followed log's stream is opened with. */
    public record LogTailTicketView(
            @Schema(requiredMode = REQUIRED, description = "Single use, bound to the caller, valid for a minute.")
            UUID ticket,

            @Schema(requiredMode = REQUIRED, description = "The partitions followed, each from its end offset.")
            List<Integer> partitions,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True when the end Follow starts from is an estimate, as on a RabbitMQ 4.x stream"
                            + " that reports no committed offset.")
            boolean endEstimated) {}

    /** What to follow. */
    public record LogTailRequest(
            @Schema(nullable = true, description = "One partition to follow; every partition when absent.")
            Integer partition,

            @Schema(nullable = true, description = "The SQL WHERE dialect, as for a filtered browse.")
            String filter) {}

    /** What the operator typed for one side of a record to produce. */
    public record ProduceSide(
            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"NONE", "TEXT", "JSON", "BASE64", "REGISTRY"},
                    description = "How content is written. NONE is no key, or a tombstone as the value; REGISTRY"
                            + " encodes a JSON object against the side's bound schema, and never registers one.")
            String encoding,

            @Schema(nullable = true, description = "The content; absent for NONE.")
            String content,

            @Schema(nullable = true, description = "REGISTRY only: a schema version; the latest when absent.")
            Integer version,

            @Schema(nullable = true, description = "REGISTRY only: the message of a Protobuf schema.")
            String messageName) {}

    /** One header of a record to produce. */
    public record ProduceHeader(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String value,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"TEXT", "BASE64"})
            String encoding) {}

    /** A record to produce, previewed first. {@code etag} is the preview's, and only produce takes it. */
    public record ProduceRequest(
            @Schema(
                    nullable = true,
                    description = "The partition to write to; the key's hash or the producer chooses" + " when absent.")
            Integer partition,

            @Schema(requiredMode = REQUIRED) ProduceSide key,
            @Schema(requiredMode = REQUIRED) ProduceSide value,
            @Schema(requiredMode = REQUIRED) List<ProduceHeader> headers,
            @Schema(nullable = true) String etag) {}

    /** How the partition is chosen, and which. */
    public record ProducePartitionView(
            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"EXPLICIT", "KEY_HASH", "PRODUCER_CHOOSES"})
            String rule,

            @Schema(nullable = true, description = "The partition when the rule is EXPLICIT.")
            Integer partition) {}

    /** One side as it will be written. */
    public record ProduceSideView(
            @Schema(requiredMode = REQUIRED) int bytes,
            @Schema(requiredMode = REQUIRED) String encoding,
            @Schema(nullable = true) String subject,
            @Schema(nullable = true) Integer version,
            @Schema(nullable = true) Integer schemaId,
            @Schema(nullable = true) String messageName,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "False when the schema type could not be validated, as JSON Schema may be.")
            boolean validated) {}

    /** What a produce would write and where, with nothing written. */
    public record ProducePreviewView(
            @Schema(requiredMode = REQUIRED) String topic,
            @Schema(requiredMode = REQUIRED) int partitions,
            @Schema(requiredMode = REQUIRED) ProducePartitionView partition,
            @Schema(requiredMode = REQUIRED) ProduceSideView key,
            @Schema(requiredMode = REQUIRED) ProduceSideView value,
            @Schema(requiredMode = REQUIRED) int headers,

            @Schema(requiredMode = REQUIRED, description = "Send this back to produce.")
            String etag,

            @Schema(requiredMode = REQUIRED) List<String> warnings) {}

    /** A record that was written. {@code reported} is false when the broker did not say where it landed. */
    public record ProducedView(
            @Schema(requiredMode = REQUIRED) boolean reported,
            @Schema(nullable = true) Integer partition,
            @Schema(nullable = true) Long offset) {}

    /** One header of a log record. */
    public record HeaderView(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "The value, or its marker when a content rule masks it.")
            String value,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"TEXT", "BASE64"},
                    description = "BASE64 when the header's bytes are not text.")
            String encoding,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "A content rule masks the value and the caller may not see it.")
            boolean masked) {}

    /** One message, expanded: the full header set, the typed property maps, and the body. */
    public record MessageDetailView(
            @Schema(requiredMode = REQUIRED, description = "The message's position on its node, opaque.")
            String position,

            @Schema(nullable = true, description = "Null on a record of a partitioned log, which has no such field.")
            Integer type,

            @Schema(nullable = true, description = "Null on a record of a partitioned log, which has no such field.")
            Boolean durable,

            @Schema(nullable = true, description = "Null on a record of a partitioned log, which has no such field.")
            Integer priority,

            @Schema(
                    nullable = true,
                    description = "When the producer stamped it, epoch milliseconds; null when it carries no time.")
            Long timestamp,

            @Schema(nullable = true, description = "Null on a record of a partitioned log, which has no such field.")
            Long expiration,

            @Schema(requiredMode = REQUIRED) long size,
            @Schema(nullable = true) String groupId,
            @Schema(nullable = true) String correlationId,
            @Schema(nullable = true) String userId,

            @Schema(nullable = true, description = "Where the sender asked for replies; null when it did not.")
            String replyTo,

            @Schema(nullable = true) String body,
            @Schema(requiredMode = REQUIRED) String bodyEncoding,

            @Schema(
                    nullable = true,
                    description =
                            "How a text body was compressed on the broker (gzip or deflate); null when it was not.")
            String bodyCompression,

            @Schema(nullable = true) String contentType,
            @Schema(requiredMode = REQUIRED) boolean bodyTruncated,
            @Schema(nullable = true) Integer observedLimitBytes,

            @Schema(
                    nullable = true,
                    description = "The node the message was read from; null for a log, which has none.")
            UUID node,

            @Schema(requiredMode = REQUIRED) Map<String, String> stringProperties,
            @Schema(requiredMode = REQUIRED) Map<String, Long> intProperties,
            @Schema(requiredMode = REQUIRED) Map<String, Long> longProperties,
            @Schema(requiredMode = REQUIRED) Map<String, Double> doubleProperties,
            @Schema(requiredMode = REQUIRED) Map<String, Boolean> booleanProperties,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The names of the string properties whose value is raw bytes, shown as base64.")
            List<String> binaryProperties,

            @Schema(requiredMode = REQUIRED) List<RedactionView> redactions,
            @Schema(requiredMode = REQUIRED) List<WithheldView> withheld,
            @Schema(requiredMode = REQUIRED) boolean tombstone,
            @Schema(nullable = true) String key,

            @Schema(
                    nullable = true,
                    allowableValues = {"TEXT", "BASE64"},
                    description = "How key is written; null with no key.")
            String keyEncoding,

            @Schema(
                    nullable = true,
                    description = "The record a schema id decoded to, or why it did not. Never an empty stand-in.")
            DecodedRecordView decoded,

            @Schema(nullable = true, description = "The key decoded with the topic's key binding, or why it did not.")
            DecodedRecordView decodedKey,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "A log record's headers, governed as properties are. Empty on a queue, whose"
                            + " properties are the typed maps.")
            List<HeaderView> headers) {}

    /** A page of messages: the shared list envelope plus the node it was read from. */
    public record MessagePageView(
            @Schema(requiredMode = REQUIRED) List<MessageSummaryView> data,
            @Schema(requiredMode = REQUIRED) int page,
            @Schema(requiredMode = REQUIRED) int pageSize,

            @Schema(
                    nullable = true,
                    description = "The broker's own message count; null when it could not be obtained, never"
                            + " a guess — see countUnavailable.")
            Long count,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Whether another page follows; when count is null, a full page counts as one.")
            boolean hasNext,

            @Schema(nullable = true, description = "Why count is null. Null whenever count is present.")
            String countUnavailable,

            @Schema(nullable = true, description = "The node the page was read from; null for a log, which has none.")
            UUID node,

            @Schema(nullable = true, description = "Where in the log the page sits; null for a queue.")
            LogView log,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The page was cut short at its byte budget: messages the broker returned are not in"
                            + " it. Ask for a smaller page, or, on a log, continue from log.next.")
            boolean truncated,

            @Schema(nullable = true, description = "Something worth saying about this page, such as why it is empty.")
            String notice,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"selector", "rahdar"},
                    description = "The filter dialect this list accepts: the broker's selector on a queue or a stream,"
                            + " Rahdar's SQL WHERE dialect on a partitioned log.")
            String filterDialect,

            @Schema(
                    nullable = true,
                    description = "What a filtered log page read to find its matches. Null when no filter was given.")
            ScanView scan,

            @Schema(
                    nullable = true,
                    description = "Set when the broker bounded the page: it shows a window of the queue's first"
                            + " messages and more remain past it. Null when the broker put no limit on the page.")
            BrowseBoundView bound) {

        /** A page the broker did not bound. */
        public MessagePageView(
                List<MessageSummaryView> data,
                int page,
                int pageSize,
                Long count,
                boolean hasNext,
                String countUnavailable,
                UUID node,
                LogView log,
                boolean truncated,
                String notice,
                String filterDialect,
                ScanView scan) {
            this(
                    data,
                    page,
                    pageSize,
                    count,
                    hasNext,
                    countUnavailable,
                    node,
                    log,
                    truncated,
                    notice,
                    filterDialect,
                    scan,
                    null);
        }

        /** The same page, with the limit the broker put on it. */
        public MessagePageView withBound(BrowseBoundView limit) {
            return new MessagePageView(
                    data,
                    page,
                    pageSize,
                    count,
                    hasNext,
                    countUnavailable,
                    node,
                    log,
                    truncated,
                    notice,
                    filterDialect,
                    scan,
                    limit);
        }
    }

    /** The limit a broker put on a browse page: what ended it, and the setting that widens it. */
    public record BrowseBoundView(
            @Schema(requiredMode = REQUIRED, description = "What ended the page and how far it reached.")
            String reason,

            @Schema(nullable = true, description = "The broker change that widens the limit; null when there is none.")
            BrowseRemedyView remedy) {}

    /** How to widen a browse limit: what to change, and the setting to copy. */
    public record BrowseRemedyView(
            @Schema(requiredMode = REQUIRED) String text,
            @Schema(nullable = true) String snippet,

            @Schema(nullable = true, description = "Such as application/xml; the language the snippet is shown in.")
            String mediaType) {}

    /**
     * What a filtered log page examined. {@code exhausted} means the scan reached the end of the log, so no further
     * record matches; otherwise more may match and the next page resumes after {@code partitions[].to}.
     */
    public record ScanView(
            @Schema(requiredMode = REQUIRED) long scanned,
            @Schema(requiredMode = REQUIRED) int matched,
            @Schema(requiredMode = REQUIRED) boolean exhausted,
            @Schema(requiredMode = REQUIRED) List<ScanRange> partitions) {}

    /** The offsets of one partition a filtered page examined, inclusive. */
    public record ScanRange(
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long from,
            @Schema(requiredMode = REQUIRED) long to) {}

    /**
     * Where the next page of a merged read resumes on one partition. The offset belongs to that partition.
     * {@code pending} names earlier offsets that sorted after a record this page showed, so the next read delivers
     * them without reading that record again.
     */
    public record PartitionResume(
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long offset,

            @Schema(
                    nullable = true,
                    description = "The offset the next read of this partition stops before, so a later page does not"
                            + " repeat a record already shown. Absent when the next read starts at offset and runs"
                            + " for a page.")
            Long end,

            @JsonInclude(JsonInclude.Include.NON_EMPTY)
            @Schema(
                    nullable = true,
                    description = "Inclusive offsets before offset that are still to deliver, as ranges such as 10 or"
                            + " 10-12.14. Absent when the next read just continues at offset.")
            String pending) {

        /** A continuation that starts at {@code offset} and does not still owe an earlier one. */
        public PartitionResume(int partition, long offset, Long end) {
            this(partition, offset, end, null);
        }

        public PartitionResume {
            if (pending != null && pending.isBlank()) {
                pending = null;
            }
        }
    }

    /**
     * Where a page of a partitioned log sits. When {@code partition} is set, {@code start} and {@code end} are that
     * partition's first offset and the one after its last, so an offset asked for past the end is an empty page that
     * says where the end is, and one before the start is read from the start with {@code retentionMoved} set.
     * When {@code partition} is null the page merges every partition: {@code next} is null, and {@code resume} holds
     * one offset per partition that still has records.
     */
    public record LogView(
            @Schema(
                    nullable = true,
                    description = "The partition this page was read from. Null when the page merges every partition.")
            Integer partition,

            @Schema(requiredMode = REQUIRED) long start,
            @Schema(requiredMode = REQUIRED) long end,

            @Schema(
                    nullable = true,
                    description = "The offset the next page of this one partition starts at; null at the end, and"
                            + " null when the page merges every partition (see resume).")
            Long next,

            @Schema(requiredMode = REQUIRED, description = "The offset asked for was already removed by retention.")
            boolean retentionMoved,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Records of open or aborted transactions are not shown, as a read-committed"
                            + " consumer would not see them.")
            boolean uncommittedHidden,

            @Schema(
                    nullable = true,
                    description = "Where the group stands on this partition, when the log is read through a group's"
                            + " subscription: its committed offset (a share group's start offset). Absent when the"
                            + " log is read as a topic, or the group has no position on the partition. Null when the page"
                            + " merges every partition: the group stands on each partition separately.")
            Long subscriptionPosition,

            @Schema(
                    nullable = true,
                    description = "Where a merged page continues: one offset per partition that still has records,"
                            + " and any earlier offsets that page still owes. Empty when a merged page is finished."
                            + " Null when the page is one partition, whose next offset is next. There is no offset that"
                            + " applies to every partition.")
            List<PartitionResume> resume) {}

    /**
     * A send or a change whose outcome is unknown (HTTP 202): it left, and the broker's confirmation never came
     * back, so it may or may not have happened. Check before sending it again (ADR-0211).
     *
     * @param inDoubt always true, so a client can tell this from an affected count
     * @param detail what happened and what to do next
     */
    public record InDoubtView(
            @Schema(requiredMode = REQUIRED) boolean inDoubt,
            @Schema(requiredMode = REQUIRED) String detail,

            @Schema(nullable = true, description = "The node acted on; null where the system has none.")
            UUID node) {}

    /** The result of a mutation: the broker's own affected count (not a dry-run estimate). */
    public record AffectedView(
            @Schema(requiredMode = REQUIRED, description = "Messages destroyed; 0 for a purge of a log.")
            long affectedCount,

            @Schema(requiredMode = REQUIRED) boolean dryRun,

            @Schema(nullable = true, description = "The node acted on; null where the system has none.")
            UUID node,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Records a purge of a log passed over without deleting them; 0 otherwise.")
            long skippedCount) {}

    /**
     * An operation that did not reach every message, or not surely. It is never reported as a plain failure: the
     * operator needs to know what already changed. An operation by ids that the broker did not confirm always
     * answers with this, so the ids to check are named.
     *
     * @param affectedCount how many were acted on
     * @param notDone every id that was not acted on: gone, refused by the broker, or never sent
     * @param unconfirmed every id that was sent and not confirmed, which may have been acted on
     * @param error why
     */
    public record PartialView(
            @Schema(requiredMode = REQUIRED) long affectedCount,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Ids that were not acted on: gone, refused by the broker, or never sent. A message"
                            + " that is not acted on does not stop the rest.")
            List<String> notDone,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Ids the broker did not confirm: each may have been acted on. Check before trying"
                            + " them again.")
            List<String> unconfirmed,

            @Schema(requiredMode = REQUIRED) String error,
            @Schema(requiredMode = REQUIRED) boolean partial,
            @Schema(requiredMode = REQUIRED) UUID node) {}

    /**
     * A point-in-time estimate from the broker for a destructive action, before it runs.
     *
     * @param affectedCount broker-side estimate ({@code countMessages(filter)} / id count / {@code MessageCount})
     * @param cap the current {@code safety.bulk-cap}
     * @param overCap whether {@code affectedCount} exceeds the cap (UI must gate an override behind typed confirmation)
     */
    public record DryRunView(
            @Schema(requiredMode = REQUIRED) long affectedCount,
            @Schema(requiredMode = REQUIRED) long cap,
            @Schema(requiredMode = REQUIRED) boolean overCap,
            @Schema(nullable = true) UUID node,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Records a purge of a log would pass over without deleting them; 0 otherwise."
                            + " The cap counts destroyed messages only, so it never applies to these.")
            long skippedCount,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "What the preview's etag holds: INCARNATION, so a resource deleted and created"
                            + " again since is refused; CONFIGURATION, so one created again with the same"
                            + " configuration is not told apart.",
                    allowableValues = {"INCARNATION", "CONFIGURATION"})
            String identityBasis) {}

    // ---- dead letters (Slice 9) -----------------------------------------

    public record DeadLetterDepth(
            @Schema(requiredMode = REQUIRED) UUID nodeId,
            @Schema(requiredMode = REQUIRED) String nodeName,

            @Schema(nullable = true, description = "Null when the node reported no depth: unknown, not empty.")
            Long depth) {}

    public record DeadLetterSubscription(
            @Schema(requiredMode = REQUIRED, description = "The subscription's canonical id.")
            String id,

            @Schema(requiredMode = REQUIRED, description = "The id of its kind, such as artemis.queue.")
            String kind,

            @Schema(requiredMode = REQUIRED, description = "The kind's name for people, singular and plural.")
            KindName kindLabel,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(
                    nullable = true,
                    description =
                            "The id of the destination it is bound to; null for a queue with no destination above it.")
            String destination,

            @Schema(nullable = true, description = "The depth over the nodes that reported one; null when none did.")
            Long totalDepth,

            @Schema(
                    requiredMode = REQUIRED,
                    description =
                            "How many nodes reported no depth, which the total leaves out rather than counts as 0.")
            int unknownDepthNodes,

            @Schema(requiredMode = REQUIRED) List<DeadLetterDepth> perNode) {}

    public record DeadLetterDestination(
            @Schema(requiredMode = REQUIRED, description = "The destination's canonical id.")
            String id,

            @Schema(requiredMode = REQUIRED, description = "The id of its kind, such as artemis.address.")
            String kind,

            @Schema(requiredMode = REQUIRED, description = "The kind's name for people, singular and plural.")
            KindName kindLabel,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = "dead-letter or expiry.")
            String purpose,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Empty on a log system, where the topic itself is the dead letters.")
            List<DeadLetterSubscription> subscriptions,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "broker when the brokers declare it, operator when mapped, convention when a naming"
                            + " rule matches its name.",
                    allowableValues = {"broker", "operator", "convention"})
            String source,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The canonical ids of the topics it collects for: an operator's mapping, or for a"
                            + " naming rule's row the origin topics seen in record headers. Empty for a broker's.")
            List<String> origins,

            @Schema(nullable = true, description = "The records in the topic; null when not known.")
            Long depth,

            @Schema(requiredMode = REQUIRED, description = "The offset each partition was re-driven up to.")
            List<DeadLetterWatermark> redrivenThrough,

            @Schema(nullable = true, description = "The operator's mapping, when there is one.")
            UUID mappingId,

            @Schema(
                    nullable = true,
                    description = "A naming rule's row only: headers once a sampled record named an origin, name"
                            + " until then.",
                    allowableValues = {"name", "headers"})
            String evidence,

            @Schema(
                    nullable = true,
                    description = "A naming rule's row only: the pattern that matched, such as {origin}.dlq.")
            String rule,

            @Schema(
                    nullable = true,
                    description = "A naming rule's row only: the canonical id of the topic the rule reads from the"
                            + " name, when that topic exists; null when unknown.")
            String nameOrigin) {}

    public record DeadLetterWatermark(
            @Schema(requiredMode = REQUIRED) int partition,
            @Schema(requiredMode = REQUIRED) long offset) {}

    public record DeadLetterMapping(
            @Schema(requiredMode = REQUIRED) UUID id,

            @Schema(requiredMode = REQUIRED, description = "The dead-letter topic's canonical id.")
            String deadLetter,

            @Schema(requiredMode = REQUIRED) List<String> origins,
            @Schema(requiredMode = REQUIRED) List<DeadLetterWatermark> redrivenThrough,
            @Schema(requiredMode = REQUIRED) String createdBy,
            @Schema(requiredMode = REQUIRED) Instant createdAt) {}

    public record DeadLetterMappingRequest(
            @NotBlank String deadLetter,

            @Schema(description = "Optional: without origins a re-drive resolves records from their headers only.")
            List<@NotBlank String> origins) {

        /** The origins, none when the request named none. */
        public List<String> originsOrEmpty() {
            return origins == null ? List.of() : origins;
        }
    }

    public record DeadLetterNaming(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "False when discovery has never listed the cluster's topics.")
            boolean topicNamesListed,

            @Schema(nullable = true, description = "Why the last listing of the topic names failed.")
            String topicNamesFailure,

            @Schema(requiredMode = REQUIRED, description = "Built-in rules switched on plus custom rules switched on.")
            int enabledRules,

            @Schema(requiredMode = REQUIRED, description = "Topics an operator excluded.")
            int excluded) {}

    public record DeadLetterView(
            @Schema(requiredMode = REQUIRED) List<DeadLetterDestination> destinations,
            @Schema(requiredMode = REQUIRED) boolean settingsAvailable,

            @Schema(nullable = true, description = "Null on a system without dead-letter topics.")
            DeadLetterNaming naming,

            @JsonInclude(JsonInclude.Include.NON_EMPTY) @Schema(description = ListGap.GAPS)
            List<ListGap> gaps) {

        /** One that is not known to leave anything out. */
        public DeadLetterView(
                List<DeadLetterDestination> destinations, boolean settingsAvailable, DeadLetterNaming naming) {
            this(destinations, settingsAvailable, naming, List.of());
        }
    }

    public record DeadLetterRule(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "builtin:<key> for a built-in rule, the row's id for a custom one.")
            String id,

            @Schema(requiredMode = REQUIRED, description = "Such as {origin}.dlq.")
            String pattern,

            @Schema(requiredMode = REQUIRED) boolean builtin,
            @Schema(requiredMode = REQUIRED) boolean enabled,

            @Schema(
                    nullable = true,
                    description = "A built-in's convention: Common, Spring Kafka or Spring Cloud Stream.")
            String convention,

            @Schema(
                    nullable = true,
                    description = "Topics the caller may read that this rule matches now, first match first; null"
                            + " when the topic names were never listed.")
            Integer matches,

            @Schema(nullable = true, description = "A custom rule's author.")
            String createdBy,

            @Schema(nullable = true, description = "When a custom rule was added.")
            Instant createdAt) {}

    public record DeadLetterRuleRequest(@NotBlank String pattern) {}

    public record DeadLetterRuleSwitch(@NotNull Boolean enabled) {}

    public record DeadLetterRuleMatch(
            @Schema(requiredMode = REQUIRED, description = "The topic's canonical id.")
            String topic,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(nullable = true, description = "The canonical id of the {origin} topic when it exists.")
            String origin,

            @Schema(
                    nullable = true,
                    description = "How the topic is shown today; null when it is not listed.",
                    allowableValues = {"broker", "operator", "convention", "excluded"})
            String listedAs) {}

    public record DeadLetterRulePreview(
            @Schema(requiredMode = REQUIRED, description = "At most 20, by topic name.")
            List<DeadLetterRuleMatch> matches,

            @Schema(requiredMode = REQUIRED, description = "Every match the caller may read.")
            int total) {}

    public record DeadLetterExclusion(
            @Schema(requiredMode = REQUIRED, description = "The topic's canonical id.")
            String topic,

            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String createdBy,
            @Schema(requiredMode = REQUIRED) Instant createdAt) {}

    public record DeadLetterExclusionRequest(@NotBlank String topic) {}
}
