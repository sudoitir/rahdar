package io.github.sudoitir.rahdar.feature.sql.web;

import io.github.sudoitir.rahdar.feature.sql.EstatePlan;
import io.github.sudoitir.rahdar.feature.sql.EstateQueryCoordinator;
import io.github.sudoitir.rahdar.feature.sql.FieldSampler;
import io.github.sudoitir.rahdar.feature.sql.QueryMark;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan;
import io.github.sudoitir.rahdar.feature.sql.QueryResult;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver;
import io.github.sudoitir.rahdar.feature.sql.SqlSearchService;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.BudgetView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.CauseView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ClausesView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ClusterEventView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ClusterPlanView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ClusterRefView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.DoneView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.EditView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.EstimateView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.FieldItemView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.FieldsView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.FixView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.GroupView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.GroupsView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.HistogramView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.KafkaExtView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.MarkView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.NoticeView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.PlannedTargetView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ProgressView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RabbitMqExtView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RangeView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RefusalView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RowExtView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RowView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ScopeView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.SearchPlanView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.SearchTimeView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.SeriesView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.TailPlanView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.TotalEstimateView;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts.Of;
import io.github.sudoitir.rahdar.platform.governance.GovernanceViews;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Domain to wire for the search. Hand-written rather than generated: every conversion here is an enum to a stable
 * string the frontend switches on, and writing them out is clearer than configuring them.
 */
@Component
public class SqlViewMapper {

    /** The ids a Kafka record's key, offset and partition appear under in a row's {@code ext}. */
    private static final String TIMESTAMP_TYPE = "timestamp_type";

    private static final String PARTITION = "partition";

    /**
     * A row as the caller may see it: every header, property and body value from the governed message, with the
     * cluster it came from and what only its own system knows.
     */
    public RowView toView(
            Of ids, QueryScopeResolver.ScopedCluster cluster, QueryResult.Row row, GovernedMessage governed) {
        Map<String, Object> shown = new java.util.LinkedHashMap<>(governed.properties());
        RowExtView ext = ext(cluster.system(), row, shown, governed.headers().get("key"));
        return new RowView(
                rowKey(ids, cluster.id(), row),
                cluster.id(),
                cluster.name(),
                cluster.system(),
                row.nodeId(),
                row.nodeName(),
                subscription(ids, row.log(), row.subscription()),
                destination(ids, row.log(), row.destination()),
                Long.toString(row.messageId()),
                row.messageType(),
                row.durable(),
                row.priority(),
                row.timestamp() > 0 ? row.timestamp() : null,
                row.expiration(),
                row.size(),
                row.jmsType(),
                governed.headers().get("correlationId"),
                governed.headers().get("groupId"),
                governed.headers().get("userId"),
                governed.headers().get("replyTo"),
                governed.body(),
                row.bodyTruncated(),
                shown,
                row.source().name(),
                text(row.observedAt()),
                text(row.lastSeenAt()),
                row.origin(),
                row.sourceMessageId() == null ? null : Long.toString(row.sourceMessageId()),
                GovernanceViews.redactions(governed),
                GovernanceViews.withheld(governed),
                governed.decoded(),
                governed.decodedKey(),
                ext);
    }

    /**
     * What the system stamped on the row is taken out of the properties, where the read left it, so a message's own
     * property of the same name is never mistaken for it.
     */
    private static RowExtView ext(String system, QueryResult.Row row, Map<String, Object> properties, String key) {
        Object timestampType = properties.remove(TIMESTAMP_TYPE);
        Object exchange = properties.remove("exchange");
        Object routingKey = properties.remove("routing_key");
        return switch (system) {
            case "kafka" ->
                new RowExtView(
                        new KafkaExtView(
                                properties.get(PARTITION) instanceof Number n ? n.longValue() : null,
                                row.messageId(),
                                key,
                                kafkaTime(timestampType)),
                        null);
            case "rabbitmq" ->
                new RowExtView(
                        null,
                        new RabbitMqExtView(
                                exchange == null ? null : String.valueOf(exchange),
                                routingKey == null ? null : String.valueOf(routingKey)));
            default -> new RowExtView(null, null);
        };
    }

    /** Kafka's {@code create_time} and {@code log_append_time}, as its own docs write them. */
    private static String kafkaTime(Object type) {
        if (type == null) {
            return null;
        }
        return switch (String.valueOf(type)) {
            case "create_time" -> "CreateTime";
            case "log_append_time" -> "LogAppendTime";
            default -> null;
        };
    }

    // ---- the stream's events ---------------------------------------------------

    public ClusterEventView toView(EstateQueryCoordinator.ClusterEvent event) {
        return new ClusterEventView(
                event.clusterId(),
                event.state().name(),
                event.reason() == null ? null : event.reason().name(),
                event.source() == null ? null : event.source().name(),
                event.examined(),
                event.matched(),
                event.cause() == null
                        ? null
                        : new CauseView(
                                event.cause().code(),
                                event.cause().message(),
                                event.cause().next()),
                event.retryable(),
                notices(event.notices()));
    }

    public ProgressView toView(EstateQueryCoordinator.Progress progress, long elapsedMs) {
        return new ProgressView(
                progress.examined(), progress.matched(), elapsedMs, progress.clustersDone(), progress.clustersTotal());
    }

    public HistogramView toView(EstateQueryCoordinator.Histogram histogram) {
        return new HistogramView(
                histogram.from(),
                histogram.to(),
                histogram.bucketMs(),
                histogram.series().stream()
                        .map(s -> new SeriesView(s.clusterId(), s.counts()))
                        .toList(),
                histogram.other());
    }

    public GroupsView toView(EstateQueryCoordinator.Groups groups) {
        return new GroupsView(
                groups.columns(),
                groups.groups().entrySet().stream()
                        .map(e -> new GroupView(e.getKey(), e.getValue()))
                        .toList(),
                groups.countedOver(),
                groups.capped());
    }

    public DoneView toView(EstateQueryCoordinator.Done done) {
        return new DoneView(
                done.status().name(),
                done.bound() == null ? null : done.bound().name(),
                done.matchedAtLeast(),
                null,
                null);
    }

    /**
     * A row's identity: the cluster, node, subscription as the row shows it, the partition where the system has
     * them, and the message id. The row and the search's {@code done} order both carry this text, so the browser
     * never rebuilds it.
     */
    public String rowKey(Of ids, UUID clusterId, QueryResult.Row row) {
        // A Kafka offset counts within its partition, so offset 7 of partition 0 and of partition 1 are two records.
        String partition = row.properties().get(PARTITION) instanceof Number n ? "/p" + n.longValue() : "";
        return clusterId + "/" + row.nodeId() + "/" + subscription(ids, row.log(), row.subscription()) + partition + "/"
                + row.messageId();
    }

    public FieldsView toView(FieldSampler.Answer answer) {
        return new FieldsView(
                answer.items().stream()
                        .map(i -> new FieldItemView(i.label(), i.detail(), i.masked()))
                        .toList(),
                answer.sampled(),
                answer.clusters());
    }

    /** A log read as a target is its own resource, a Kafka topic or a RabbitMQ stream, so its id is the log's. */
    private static String subscription(Of ids, String log, String name) {
        return log != null ? log : ids.subscription(name);
    }

    private static String destination(Of ids, String log, String name) {
        return log != null ? log : ids.destination(name);
    }

    private List<NoticeView> notices(List<QueryPlan.Notice> notices) {
        return notices.stream()
                .map(n -> new NoticeView(n.kind().name(), n.detail()))
                .toList();
    }

    private String text(java.time.Instant instant) {
        return instant == null ? null : instant.toString();
    }

    /** The plan of a text that does not parse: nothing but the findings. */
    public SearchPlanView toPlanView(SqlSearchService.Planned.Invalid invalid) {
        return new SearchPlanView(
                sha256(invalid.text()),
                "MESSAGES",
                EstatePlan.Verdict.INVALID.name(),
                invalid.marks().stream().map(this::toView).toList(),
                new ScopeView("ALL", null, List.of(), List.of(), 0, 0),
                new SearchTimeView("NONE", null, null, null, null),
                List.of(),
                new TotalEstimateView(null, "The search does not parse.", 0, 0),
                new BudgetView(0, 0, 0, 0, 0, 0),
                List.of(),
                new TailPlanView(false, "The search does not parse.", null),
                null);
    }

    // ---- the plan across clusters --------------------------------------------

    public SearchPlanView toPlanView(EstatePlan plan) {
        long clusters = plan.clusters().size();
        long targets =
                plan.clusters().stream().mapToInt(c -> c.targets().size()).sum();
        return new SearchPlanView(
                sha256(plan.ast().text()),
                plan.ast().statement().name(),
                plan.verdict().name(),
                plan.marks().stream().map(this::toView).toList(),
                new ScopeView(
                        plan.scope().kind().name(),
                        range(plan.scope().clause()),
                        plan.scope().searched().stream().map(this::toRef).toList(),
                        plan.scope().notReadable().stream().map(this::toRef).toList(),
                        plan.scope().leftOut(),
                        plan.scope().hiddenNamed()),
                new SearchTimeView(
                        plan.time().kind().name(),
                        range(plan.time().clause()),
                        plan.time().from() == null ? null : plan.time().from().toString(),
                        plan.time().to() == null ? null : plan.time().to().toString(),
                        plan.time().relative() == null
                                ? null
                                : plan.time().relative().toString()),
                plan.clusters().stream().map(this::toView).toList(),
                new TotalEstimateView(
                        plan.estimate().messages(), plan.estimate().unavailableReason(), (int) clusters, (int) targets),
                new BudgetView(
                        plan.budget().maxTargets(),
                        plan.budget().scanCap(),
                        plan.budget().maxRows(),
                        plan.budget().costCeiling(),
                        plan.budget().timeoutMs(),
                        plan.budget().clustersAtOnce()),
                plan.fixes().stream().map(this::toView).toList(),
                new TailPlanView(
                        plan.tail().allowed(),
                        plan.tail().reason(),
                        plan.tail().fix() == null ? null : toView(plan.tail().fix())),
                plan.clauses() == null
                        ? null
                        : new ClausesView(
                                range(plan.clauses().select()),
                                range(plan.clauses().from()),
                                range(plan.clauses().where()),
                                range(plan.clauses().groupBy()),
                                range(plan.clauses().orderBy()),
                                range(plan.clauses().limit())));
    }

    public MarkView toView(QueryMark mark) {
        return new MarkView(
                mark.severity().name().toLowerCase(Locale.ROOT),
                mark.code(),
                mark.message(),
                range(mark.range()),
                mark.fixes().stream().map(this::toView).toList());
    }

    public FixView toView(QueryMark.Fix fix) {
        return new FixView(
                fix.label(),
                fix.edits().stream()
                        .map(e -> new EditView(e.from(), e.to(), e.insert()))
                        .toList());
    }

    private ClusterPlanView toView(EstatePlan.ClusterPlan cluster) {
        return new ClusterPlanView(
                toRef(cluster.cluster()),
                cluster.source().name(),
                cluster.targets().stream()
                        .map(t -> new PlannedTargetView(
                                t.subscription(),
                                t.source().name(),
                                toView(t.estimate()),
                                t.refused() == null
                                        ? null
                                        : new RefusalView(
                                                t.refused().code(),
                                                t.refused().message(),
                                                t.refused().fix())))
                        .toList(),
                cluster.pushed(),
                cluster.scanned(),
                cluster.timeBound().name(),
                toView(cluster.estimate()),
                notices(cluster.notices()));
    }

    private EstimateView toView(EstatePlan.Estimate estimate) {
        return new EstimateView(estimate.messages(), estimate.unavailableReason());
    }

    /** The environment is attached by the caller that knows it; the plan itself does not carry one. */
    private ClusterRefView toRef(QueryScopeResolver.ScopedCluster cluster) {
        return new ClusterRefView(cluster.id(), cluster.name(), cluster.system(), null);
    }

    private static RangeView range(QueryMark.Range range) {
        return range == null ? null : new RangeView(range.from(), range.to());
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
