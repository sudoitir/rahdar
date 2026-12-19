package io.github.sudoitir.rahdar.feature.sql.web;

import io.github.sudoitir.rahdar.feature.sql.EstatePlan;
import io.github.sudoitir.rahdar.feature.sql.QueryMark;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan;
import io.github.sudoitir.rahdar.feature.sql.QueryResult;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver;
import io.github.sudoitir.rahdar.feature.sql.SqlTailPoller;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.BoundView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.BudgetView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ClausesView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ClusterPlanView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ClusterRefView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.EditView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.EstimateView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.FixView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.MarkView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.NoticeView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.PlanView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.PlannedTargetView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.QueryPlanView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RangeView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RefusalView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ResultView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RowView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ScopeView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.SqlNodeOutcomeView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.TailPlanView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.TailStatusView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.TargetView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.TimeView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.TotalEstimateView;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts.Of;
import io.github.sudoitir.rahdar.platform.governance.GovernanceViews;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Domain to wire for the SQL Console. Hand-written rather than generated: every
 * conversion here is an enum to a stable string the frontend switches on, and
 * writing them out is clearer than configuring them.
 */
@Component
public class SqlViewMapper {

    public QueryPlanView toView(Of ids, QueryPlan plan) {
        return new QueryPlanView(
                plan.resolvedSource().name(),
                plan.targets().stream()
                        .map(t -> new TargetView(
                                t.nodeId(),
                                t.nodeName(),
                                subscription(ids, t.log(), t.subscription()),
                                destination(ids, t.log(), t.destination()),
                                t.messageCount()))
                        .toList(),
                plan.selector(),
                plan.requiresScan(),
                plan.pushedDown(),
                plan.scanned(),
                plan.estimatedMessagesExamined(),
                plan.effectiveLimit(),
                plan.captured(),
                notices(plan.notices()));
    }

    public ResultView toView(Of ids, QueryResult result, QueryPlan plan) {
        return new ResultView(
                result.nodes().stream().map(n -> toView(ids, n)).toList(),
                result.boundsReached().stream()
                        .map(b -> new BoundView(b.kind().name(), b.value()))
                        .toList(),
                notices(result.notices()),
                result.isPartial(),
                toView(ids, plan));
    }

    /** A row as the caller may see it: every header, property and body value from the governed message. */
    public RowView toView(Of ids, QueryResult.Row row, GovernedMessage governed) {
        return new RowView(
                row.nodeId(),
                row.nodeName(),
                subscription(ids, row.log(), row.subscription()),
                destination(ids, row.log(), row.destination()),
                row.messageId(),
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
                governed.properties(),
                row.source().name(),
                text(row.observedAt()),
                text(row.lastSeenAt()),
                row.origin(),
                row.sourceMessageId(),
                GovernanceViews.redactions(governed),
                GovernanceViews.withheld(governed),
                governed.decoded(),
                governed.decodedKey());
    }

    public SqlNodeOutcomeView toView(Of ids, QueryResult.NodeOutcome outcome) {
        return new SqlNodeOutcomeView(
                outcome.nodeId(),
                outcome.nodeName(),
                subscription(ids, outcome.log(), outcome.subscription()),
                outcome.status().name(),
                outcome.examined(),
                outcome.matched(),
                outcome.detail());
    }

    public TailStatusView toView(SqlTailPoller.TailStatus status) {
        return new TailStatusView(
                status.enqueued(),
                status.shown(),
                status.polls(),
                text(status.lastPollAt()),
                status.everyMessageMatches());
    }

    /**
     * A log read as a target is its own resource, a Kafka topic or a RabbitMQ stream, so its id is the log's and
     * not the name built under the first subscription kind of the system.
     */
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

    private String text(Instant instant) {
        return instant == null ? null : instant.toString();
    }

    // ---- the plan across clusters --------------------------------------------

    public PlanView toPlanView(EstatePlan plan) {
        long clusters = plan.clusters().size();
        long targets =
                plan.clusters().stream().mapToInt(c -> c.targets().size()).sum();
        return new PlanView(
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
                new TimeView(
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

    private FixView toView(QueryMark.Fix fix) {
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
