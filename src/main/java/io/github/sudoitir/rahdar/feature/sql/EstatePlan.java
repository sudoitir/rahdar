package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.QueryAst.Clauses;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.TimeWindow;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Fix;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan.Notice;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.Kind;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import java.util.List;

/**
 * What a search across clusters will do, worked out without contacting a broker (design 1.2 of the message-search
 * change): which clusters it reads, how each answers, what it is expected to cost against the budget, and the edits
 * that fix a query that is too wide. The per-cluster {@link QueryPlan}s inside are what the executors run.
 *
 * @param verdict {@code INVALID} when a mark is an error, {@code OVER_BUDGET} when the plan exceeds a bound and
 *     {@code fixes} offers a way out, else {@code OK}
 * @param marks every finding about the text, parser errors excluded: those refuse before a plan exists
 * @param clauses where each clause stands in the text; null for a query not parsed from text
 * @param fixes non-empty when the verdict is {@code OVER_BUDGET}
 */
public record EstatePlan(
        QueryAst ast,
        Verdict verdict,
        List<QueryMark> marks,
        Scope scope,
        TimeWindow time,
        List<ClusterPlan> clusters,
        Estimate estimate,
        Budget budget,
        List<Fix> fixes,
        Tail tail,
        Clauses clauses) {

    public enum Verdict {
        OK,
        OVER_BUDGET,
        INVALID
    }

    /**
     * A number of messages, or why there is none. {@code messages} null never means zero; when only some targets are
     * unknown it is a lower bound and the reason says so.
     */
    public record Estimate(Long messages, String unavailableReason) {

        public static Estimate of(long messages) {
            return new Estimate(messages, null);
        }

        public static Estimate unknown(String reason) {
            return new Estimate(null, reason);
        }
    }

    /**
     * The clusters the search reads.
     *
     * @param clause the top-level cluster conjunct the picker may replace; null for ALL and CUSTOM
     * @param searched readable and able to answer
     * @param notReadable visible, but the caller holds no {@code message:read} there
     * @param leftOut readable but able neither to browse nor to capture; a count, as there is nothing to name
     * @param hiddenNamed names the caller cannot see; never the names
     */
    public record Scope(
            Kind kind,
            Range clause,
            List<ScopedCluster> searched,
            List<ScopedCluster> notReadable,
            int leftOut,
            int hiddenNamed,
            List<Refused> refused) {}

    /**
     * A readable cluster the search cannot read at all, with the reason the planner gave: it is reported as not
     * searched, never as a complete read of nothing.
     */
    public record Refused(ScopedCluster cluster, String message, boolean unreachable) {}

    /** How a cluster is read: its live brokers, the index, or both. */
    public enum Source {
        BROKER,
        INDEX,
        MIXED
    }

    /** How the query's time bound reaches the data: by seek, in the broker's selector, by a scan, or not at all. */
    public enum TimeBound {
        SEEK,
        SELECTOR,
        SCAN,
        NONE
    }

    /** One cluster's part of the plan. {@code plan} is what its executor runs. */
    public record ClusterPlan(
            ScopedCluster cluster,
            Source source,
            List<TargetPlan> targets,
            List<String> pushed,
            List<String> scanned,
            TimeBound timeBound,
            Estimate estimate,
            List<Notice> notices,
            QueryPlan plan) {}

    /** One queue or log of a cluster, and why it cannot be read when it cannot. */
    public record TargetPlan(String subscription, Source source, Estimate estimate, Refusal refused) {}

    /** A target the search will not read: a stable code, the reason, and what to do about it. */
    public record Refusal(String code, String message, String fix) {}

    /** The bounds the search runs under. */
    public record Budget(
            int maxTargets, long scanCap, int maxRows, long costCeiling, long timeoutMs, int clustersAtOnce) {}

    /** Whether the search may be followed live, and when not, why and the edit that allows it. */
    public record Tail(boolean allowed, String reason, Fix fix) {}
}
