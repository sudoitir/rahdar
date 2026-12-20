package io.github.sudoitir.rahdar.feature.sql.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.core.DecodedRecordView;
import io.github.sudoitir.rahdar.platform.governance.GovernanceViews.RedactionView;
import io.github.sudoitir.rahdar.platform.governance.GovernanceViews.WithheldView;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ProblemDetail;

/**
 * Message search's wire shapes (ADR-0058). Provenance and incompleteness are
 * carried in the data rather than reconstructed by the client: a row says which
 * backend produced it, a result says which nodes did not answer and which bound it
 * hit, and a plan says what a query will cost before it runs.
 */
public final class SqlViews {

    private SqlViews() {}

    @Schema(description = "A search to plan: its text, in the body so it never appears in a URL.")
    public record PlanRequest(String query) {}

    @Schema(description = "A search to run, or to run and follow.")
    public record QueryRequest(
            @Schema(nullable = true, description = "The search text. Exactly one of query and savedId.")
            String query,

            @Schema(
                    nullable = true,
                    description = "A saved search to run: its stored text, under the caller's own permissions.")
            UUID savedId,

            @Schema(description = "RUN reads once; TAIL reads, then follows what arrives.")
            String mode,

            @Schema(
                    nullable = true,
                    description = "Clusters of an earlier search to read again; the others are not read.")
            List<UUID> only,

            @Schema(nullable = true, description = "The search these clusters were retried from.")
            UUID parentId,

            @Schema(
                    nullable = true,
                    description = "The cursor from done.more of the same search, to load the next rows.")
            String after) {}

    @Schema(description = "A search that was accepted: open the stream with the ticket to read it.")
    public record QueryAcceptedView(
            UUID queryId,

            @Schema(description = "Single use, valid for a minute, bound to the caller.")
            UUID ticket,

            String expiresAt,
            SearchPlanView plan) {}

    @Schema(description = "Something true about a plan or result that changes how it should be read.")
    public record NoticeView(String code, String message) {}

    @Schema(description = "A message, and where it came from.")
    public record RowView(
            @Schema(
                    requiredMode = REQUIRED,
                    description = "This row's identity in a result, made by the server so the order a search answers"
                            + " with names the same rows. Opaque: compare it, do not parse it.")
            String key,

            UUID clusterId,
            String clusterName,

            @Schema(description = "kafka, artemis, activemq or rabbitmq.")
            String system,

            @Schema(description = "The node holding the message. Identity is (cluster, node, subscription, messageId).")
            UUID nodeId,

            String nodeName,
            @Schema(description = "The subscription's id.") String subscription,

            @Schema(description = "The id of the destination the subscription is bound to.")
            String destination,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The broker's id for the message, as text: an ActiveMQ Classic id is a 64-bit"
                            + " number a JSON number cannot carry exactly.")
            String messageId,

            int messageType,
            boolean durable,
            int priority,

            @Schema(
                    nullable = true,
                    description = "When the producer stamped it, epoch milliseconds; null when it carries no time.")
            Long timestamp,

            long expiration,
            long size,
            String jmsType,
            String correlationId,
            String groupId,
            String userId,
            String replyTo,
            String body,

            @Schema(description = "The management channel cut this body, so a body predicate may be a false negative.")
            boolean bodyTruncated,

            Map<String, Object> properties,

            @Schema(description = "BROKER or INDEX — an INDEX row may have been consumed since.")
            String source,

            @Schema(description = "When the index observed it. Null for a live broker row.")
            String observedAt,

            @Schema(description = "When the index last still saw it on its queue.")
            String lastSeenAt,

            @Schema(
                    description = "SAMPLED or CAPTURED for an indexed row, null for a live one. A sampled row"
                            + " says a poll saw this message; a captured one says the address routed it.")
            String origin,

            @Schema(
                    description = "The message's id on its source queue, for a captured row. Null when the"
                            + " broker did not record the message's origin id, which is what makes verifying it"
                            + " against the live broker impossible. Text, as messageId is.")
            String sourceMessageId,

            @Schema(description = "Every sensitive value in this row, masked or shown in clear by grant.")
            List<RedactionView> redactions,

            @Schema(description = "Content of this row that was not shown, and why.")
            List<WithheldView> withheld,

            @Schema(
                    nullable = true,
                    description =
                            "The record a schema id decoded to, or why it did not. Null when this row was not decoded.")
            DecodedRecordView decoded,

            @Schema(nullable = true, description = "The key decoded with the topic's key binding.")
            DecodedRecordView decodedKey,

            @Schema(description = "What the message's own system says that no header carries.")
            RowExtView ext) {}

    @Schema(description = "What only a message's own system knows.")
    public record RowExtView(
            @Schema(nullable = true) KafkaExtView kafka,
            @Schema(nullable = true) RabbitMqExtView rabbitmq) {}

    @Schema(description = "A Kafka record's own place and time.")
    public record KafkaExtView(
            @Schema(nullable = true) Long partition,
            long offset,
            @Schema(nullable = true) String key,

            @Schema(nullable = true, description = "CreateTime or LogAppendTime.")
            String timestampType) {}

    @Schema(description = "Where a RabbitMQ message was published.")
    public record RabbitMqExtView(
            @Schema(nullable = true) String exchange,
            @Schema(nullable = true) String routingKey) {}

    @Schema(description = "A cluster's state in the search, sent at every change.")
    public record ClusterEventView(
            UUID clusterId,

            @Schema(description = "QUEUED, RUNNING, COMPLETE, PARTIAL, FAILED, NOT_SEARCHED or NOT_SUPPORTED.")
            String state,

            @Schema(
                    nullable = true,
                    description =
                            "PERMISSION, UNREADABLE, UNMATCHED, NO_COLUMN, BUDGET, BUSY or REVOKED, when the state says why.")
            String reason,

            @Schema(nullable = true, description = "BROKER, INDEX or MIXED.")
            String source,

            long examined,
            long matched,
            @Schema(nullable = true) CauseView cause,
            boolean retryable,
            List<NoticeView> notices) {}

    @Schema(description = "Why a cluster is partial or failed, and what to do next.")
    public record CauseView(String code, String message, String next) {}

    @Schema(description = "A batch of rows.")
    public record RowsEventView(List<RowView> rows) {}

    @Schema(description = "How far the search has got.")
    public record ProgressView(long examined, long matched, long elapsedMs, int clustersDone, int clustersTotal) {}

    @Schema(description = "Matches over time, per cluster.")
    public record HistogramView(long from, long to, long bucketMs, List<SeriesView> series, List<Long> other) {}

    @Schema(description = "One cluster's matches per bucket.")
    public record SeriesView(UUID clusterId, List<Long> counts) {}

    @Schema(description = "Counts per group of a COUNT(*) search.")
    public record GroupsView(List<String> columns, List<GroupView> groups, long countedOver, boolean capped) {}

    @Schema(description = "One group and its count.")
    public record GroupView(
            @ArraySchema(
                    schema =
                            @Schema(
                                    nullable = true,
                                    description = "One value per GROUP BY column, null where the message has none."))
            List<String> key,

            long count) {}

    @Schema(description = "What a live tail has held back and cannot have seen.")
    public record TailEventView(
            @Schema(description = "Rows the rate cap kept from delivery.")
            long held,

            EstimateView gap) {}

    @Schema(description = "How the search ended.")
    public record DoneView(
            @Schema(description = "COMPLETE, PARTIAL or STOPPED. Stopped is never complete.")
            String status,

            @Schema(nullable = true, description = "SCAN_CAP, ROW_CAP, TIMEOUT, USER or LIFETIME.")
            String bound,

            long matchedAtLeast,

            @Schema(nullable = true, description = "Where to read on from when rows were left; null until then.")
            MoreView more,

            @Schema(
                    nullable = true,
                    description = "For a query with ORDER BY: the keys of the rows that are the answer, in the query's"
                            + " order across every cluster and cut to its LIMIT. Rows streamed that are not listed"
                            + " are not part of it. Null when the query does not order its rows.")
            List<String> order) {}

    @Schema(description = "A cursor to read the next rows from.")
    public record MoreView(String cursor) {}

    /**
     * One frame on the search stream. Exactly one field is set, and the SSE event name says which: {@code cluster},
     * {@code rows}, {@code progress}, {@code histogram}, {@code groups}, {@code tail}, {@code done} or {@code error}.
     * Declared as one record so every frame shape reaches the generated client, which cannot describe a stream any
     * other way.
     */
    @Schema(description = "One frame on the search stream. The SSE event name says which field is set.")
    public record StreamFrameView(
            ClusterEventView cluster,
            RowsEventView rows,
            ProgressView progress,
            HistogramView histogram,
            GroupsView groups,
            TailEventView tail,
            DoneView done,
            ProblemDetail error) {}

    @Schema(description = "Which indexed row to look for on the live broker.")
    public record VerifyRequest(UUID clusterId, UUID nodeId, String subscription, String messageId, long timestamp) {}

    @Schema(description = "Whether an indexed row is still on the broker.")
    public record VerifyView(
            @Schema(
                    description = "PRESENT, GONE or UNKNOWN. UNKNOWN is not GONE: a read that could not"
                            + " settle the question is never reported as an absence.")
            String presence,

            String detail) {}

    // ---- index subscriptions -------------------------------------------

    @Schema(description = "A request to start capturing a queue's messages into the index.")
    public record IndexSubscriptionRequest(
            String subscriptionPattern,
            Integer retentionDays,
            Long intervalMs,
            Boolean enabled,

            @Schema(
                    description = "SAMPLE polls the queue and records what it saw; CAPTURE installs a"
                            + " divert-fed tap on every live node and records everything the address"
                            + " routed. CAPTURE mutates broker routing and needs capture:write.",
                    allowableValues = {"SAMPLE", "CAPTURE"})
            String mode,

            @Schema(description = "Messages the capture queue holds before the broker drops the oldest.")
            Long ringSize,

            @Schema(description = "An Artemis filter applied by the divert, narrowing both load and exposure.")
            String filterString,

            @Schema(description = "Payload bytes this subscription may hold before it degrades.")
            Long maxBytes,

            @Schema(description = "Messages per second this subscription may ingest.")
            Integer maxRate,

            @Schema(description = "Bytes of body stored per message; a longer body is stored truncated.")
            Integer bodyCapBytes) {}

    @Schema(
            description = "What creating a capture subscription would do, without doing it: what it covers, where,"
                    + " how much it may hold, and the broker objects and configuration it amounts to.")
    public record CapturePreviewView(
            @Schema(
                    description =
                            "The ids of the destinations the pattern resolves to. Rahdar's own capture destinations are"
                                    + " never included.")
            List<String> destinations,

            @Schema(description = "The live nodes the tap would be installed on.")
            List<String> nodes,

            @Schema(description = "Messages each capture queue holds before the broker drops the oldest.")
            long ringMessages,

            @Schema(description = "Bytes each capture queue holds before the broker drops the oldest.")
            long ringBytes,

            @Schema(description = "The broker objects created on every listed node.")
            List<String> brokerObjects,

            @Schema(description = "The equivalent permanent broker.xml for a configuration-managed estate.")
            String brokerXml,

            @Schema(
                    nullable = true,
                    description = "Why capture would be refused as things stand, or null when it would not.")
            String refusal) {}

    @Schema(description = "What capture is doing on one node. Per node, because a tap is a node-local object.")
    public record CaptureNodeView(
            UUID nodeId,
            String nodeName,

            @Schema(allowableValues = {"PENDING", "ACTIVE", "DEGRADED", "FAILED"})
            String state,

            @Schema(description = "Why it is in that state, in the words to show the operator.")
            String detail,

            @Schema(description = "When this node started being captured. Null when it never has been.")
            String capturedFrom,

            long droppedEstimate) {}

    @Schema(description = "One index subscription and what it currently holds.")
    public record IndexSubscriptionView(
            UUID id,
            String subscriptionPattern,
            int retentionDays,
            long intervalMs,
            String captureFrom,
            String createdAt,
            String createdBy,
            boolean enabled,

            @Schema(description = "How many messages this subscription is currently holding.")
            long messagesHeld,

            @Schema(description = "Approximate bytes of message payload held.")
            long bytesHeld,

            @Schema(description = "The oldest observation still held, or null when nothing is held.")
            String oldestObservedAt,

            @Schema(
                    description = "Why this subscription is recording nothing, or null when it is running."
                            + " An empty index and a subscription whose pattern matches no queue look"
                            + " identical from a query, so the reason is stated here.")
            String notCapturing,

            @Schema(
                    description = "True while a sampled subscription is still indexing the messages that were"
                            + " already on its queues when it started. That walk is spread over several polls to"
                            + " bound broker load, and until it finishes the index is not up to date.")
            boolean backlogInProgress,

            @Schema(
                    description = "SAMPLE or CAPTURE. A sampled subscription records what a poll saw;"
                            + " a captured one records what the address routed.")
            String mode,

            long ringSize,
            String filterString,
            long maxBytes,
            int maxRate,
            int bodyCapBytes,

            @Schema(
                    description = "Capture state per node. Empty for a sampled subscription. A node missing"
                            + " from this list is one capture has not reached, which is not the same as one"
                            + " that is capturing nothing.")
            List<CaptureNodeView> nodes) {}

    // ---- the plan across clusters (design 1.2 of the message-search change) ----

    @Schema(description = "A range of the query text: UTF-16 offsets, half-open.")
    public record RangeView(int from, int to) {}

    @Schema(description = "One replacement of part of the query text.")
    public record EditView(int from, int to, String insert) {}

    @Schema(description = "A labelled set of edits that fixes a finding.")
    public record FixView(String label, List<EditView> edits) {}

    @Schema(description = "A finding about the query text, with where it is and how to fix it.")
    public record MarkView(
            @Schema(description = "error, warning or info.") String severity,

            @Schema(description = "A stable code such as UNKNOWN_COLUMN or OVER_BUDGET.")
            String code,

            String message,
            @Schema(nullable = true) RangeView range,
            List<FixView> fixes) {}

    @Schema(description = "A cluster as a search names it.")
    public record ClusterRefView(
            UUID id,
            String name,

            @Schema(description = "kafka, artemis, activemq or rabbitmq.")
            String system,

            @Schema(nullable = true, description = "The cluster's environment, when it has one.")
            String environment) {}

    @Schema(description = "A number of messages, or why there is none. Null never means zero.")
    public record EstimateView(
            @Schema(nullable = true) Long messages,
            @Schema(nullable = true) String unavailableReason) {}

    @Schema(description = "An estimate over every cluster of the search.")
    public record TotalEstimateView(
            @Schema(nullable = true) Long messages,
            @Schema(nullable = true) String unavailableReason,
            int clusters,
            int targets) {}

    @Schema(description = "The clusters a search reads, and the ones it does not.")
    public record ScopeView(
            @Schema(description = "ALL, LIST or CUSTOM.") String kind,

            @Schema(nullable = true, description = "The cluster conjunct the picker may replace.")
            RangeView clause,

            List<ClusterRefView> searched,
            List<ClusterRefView> notReadable,

            @Schema(description = "Readable clusters that can neither browse nor capture.")
            int leftOut,

            @Schema(description = "Names the caller cannot see; never the names.")
            int hiddenNamed) {}

    @Schema(description = "How the query bounds time.")
    public record SearchTimeView(
            @Schema(description = "NONE, RELATIVE, ABSOLUTE or CUSTOM.")
            String kind,

            @Schema(nullable = true) RangeView clause,
            @Schema(nullable = true) String from,
            @Schema(nullable = true) String to,

            @Schema(nullable = true, description = "How far back a relative window reaches, as an ISO-8601 duration.")
            String relative) {}

    @Schema(description = "One queue or log of a cluster.")
    public record PlannedTargetView(
            String subscription,
            @Schema(description = "BROKER or INDEX.") String source,
            EstimateView estimate,
            @Schema(nullable = true) RefusalView refused) {}

    @Schema(description = "A target the search will not read.")
    public record RefusalView(
            String code,
            String message,
            @Schema(nullable = true) String fix) {}

    @Schema(description = "One cluster's part of a plan.")
    public record ClusterPlanView(
            ClusterRefView cluster,
            @Schema(description = "BROKER, INDEX or MIXED.") String source,
            List<PlannedTargetView> targets,

            @Schema(description = "Predicates the broker or index evaluates.")
            List<String> pushed,

            @Schema(description = "Predicates Rahdar evaluates.")
            List<String> scanned,

            @Schema(description = "SEEK, SELECTOR, SCAN or NONE.")
            String timeBound,

            EstimateView estimate,
            List<NoticeView> notices) {}

    @Schema(description = "The bounds a search runs under.")
    public record BudgetView(
            int maxTargets, long scanCap, int maxRows, long costCeiling, long timeoutMs, int clustersAtOnce) {}

    @Schema(description = "Whether the search may be followed live.")
    public record TailPlanView(
            boolean allowed,
            @Schema(nullable = true) String reason,
            @Schema(nullable = true) FixView fix) {}

    @Schema(description = "The range of each clause of the query; null for a clause it does not have.")
    public record ClausesView(
            RangeView select,
            RangeView from,
            @Schema(nullable = true) RangeView where,
            @Schema(nullable = true) RangeView groupBy,
            @Schema(nullable = true) RangeView orderBy,
            @Schema(nullable = true) RangeView limit) {}

    @Schema(description = "What a search across clusters will do, worked out without contacting a broker.")
    public record SearchPlanView(
            @Schema(description = "SHA-256 of the query text in hex; the client drops an answer for stale text.")
            String queryHash,

            @Schema(description = "MESSAGES or COUNT.") String statement,

            @Schema(description = "OK, OVER_BUDGET or INVALID.")
            String verdict,

            List<MarkView> marks,
            ScopeView scope,
            SearchTimeView time,
            List<ClusterPlanView> clusters,
            TotalEstimateView estimate,
            BudgetView budget,

            @Schema(description = "Non-empty when the verdict is OVER_BUDGET.")
            List<FixView> fixes,

            TailPlanView tail,
            @Schema(nullable = true) ClausesView clauses) {}

    // ---- the catalogue and completion ----------------------------------------

    @Schema(description = "What the dialect offers, for completion and help.")
    public record SearchCatalogueView(
            List<CatalogueColumnView> columns,
            List<CatalogueFunctionView> functions,
            List<String> keywords,
            List<WildcardView> wildcards,
            List<ExampleView> examples) {}

    public record CatalogueColumnView(
            String name,
            String type,
            List<String> systems,

            @Schema(description = "Whether the broker's selector evaluates it, which costs nothing.")
            boolean pushdown,

            String description) {}

    public record CatalogueFunctionView(String name, String signature, String description) {}

    public record WildcardView(String system, String rule, String example) {}

    public record ExampleView(String title, String query, List<String> systems) {}

    @Schema(description = "What to complete, and what has been typed of it.")
    public record FieldsRequest(
            String from,

            @Schema(nullable = true, description = "Clusters to sample; null for every one the caller may read.")
            List<UUID> clusterIds,

            @Schema(description = "HEADER, PROPERTY, JSON_PATH or VALUE.")
            String kind,

            @Schema(nullable = true, description = "For VALUE, the field whose values are wanted.")
            String field,

            String prefix) {}

    @Schema(description = "What to offer for the word being typed.")
    public record FieldsView(List<FieldItemView> items, int sampled, int clusters) {}

    public record FieldItemView(
            String label,
            @Schema(nullable = true) String detail,

            @Schema(description = "Shown masked to this caller.")
            boolean masked) {}

    @Schema(description = "A search to keep: its name, its text and who may read it.")
    public record SavedQueryRequest(
            String name,
            String query,

            @Schema(description = "PRIVATE or SHARED; PRIVATE when absent.")
            String visibility) {}

    public record OwnerView(UUID id, String name) {}

    @Schema(description = "A saved search as the caller reads it.")
    public record SavedQueryView(
            UUID id,
            String name,

            @Schema(description = "Clusters the caller cannot see are shown as '(hidden cluster)'.")
            String query,

            String visibility,
            OwnerView owner,
            boolean mine,
            String updatedAt,

            @Schema(description = "How many clusters in the text the caller cannot see.")
            int hiddenClusters) {}

    public record HistoryItemView(
            UUID id,
            String ranAt,
            String query,
            int clusters,
            long rows,

            @Schema(description = "COMPLETE, PARTIAL, STOPPED, FAILED or REFUSED.")
            String outcome,

            @Schema(nullable = true) Long durationMs) {}

    @Schema(description = "The caller's own history, newest first.")
    public record HistoryView(
            List<HistoryItemView> items,

            @Schema(nullable = true, description = "Pass as before for the page that follows.")
            String next) {}
}
