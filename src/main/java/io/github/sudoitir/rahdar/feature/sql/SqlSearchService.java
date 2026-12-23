package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.EstatePlan.ClusterPlan;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * A search across the estate, up to the point of running it: the text is parsed, the clusters the caller may read
 * are told from the ones they may not, each is planned, and the plan is checked against the budget and the content
 * policy. {@link #plan} reports every problem as a finding, so the editor can lint with it; {@link #prepare} refuses
 * with the exception that names the same finding.
 */
@Service
@RequiredArgsConstructor
public class SqlSearchService {

    private static final String MASKED_FIELD = "MASKED_FIELD";

    private final SqlQueryParser parser;
    private final QueryScopeResolver scopes;
    private final QueryPlanner planner;
    private final SqlGovernance governance;

    /** What a text came to: a plan, or the findings that stop it from having one. */
    public sealed interface Planned {

        /** A plan, which may itself be invalid or over budget. */
        record Valid(EstatePlan plan) implements Planned {}

        /** The text does not parse. */
        record Invalid(String text, List<QueryMark> marks) implements Planned {}
    }

    /** Plans a text without refusing: contacts no broker, and answers for an invalid one too. */
    public Planned plan(String text) {
        QueryAst ast;
        try {
            ast = parser.parse(text);
        } catch (SqlSyntaxException e) {
            return new Planned.Invalid(text, List.of(markOf(e, text)));
        }
        EstatePlan plan = planner.planEstate(ast, scopes.resolve(ast));
        List<QueryMark> masked = maskedMarks(plan);
        return new Planned.Valid(masked.isEmpty() ? plan : invalid(plan, masked));
    }

    /**
     * A plan that may be run, for a caller who is about to.
     *
     * @throws SqlSyntaxException when the text does not parse
     * @throws InvalidSearchException when it names something the caller cannot search
     * @throws GovernanceRefusedException when it filters on a field masked for the caller
     * @throws CostRefusedException when it is over budget
     * @throws TailTooWideException when a tail is asked for and the search is too wide to follow
     */
    public EstatePlan prepare(String text, boolean tail) {
        return prepare(text, tail, null);
    }

    /**
     * As {@link #prepare(String, boolean)}, with a relative time clause held at {@code pinnedAt}, the instant the
     * search first ran: a continuation reads the same window as the run it continues.
     */
    public EstatePlan prepare(String text, boolean tail, Instant pinnedAt) {
        QueryAst ast = parser.parse(text);
        if (pinnedAt != null) {
            ast = PinnedTime.at(ast, pinnedAt, Instant.now());
        }
        EstatePlan plan = planner.planEstate(ast, scopes.resolve(ast));
        List<QueryMark> masked = maskedMarks(plan);
        if (!masked.isEmpty()) {
            throw new GovernanceRefusedException(governance.maskedField(ast), firstCluster(plan), masked);
        }
        if (plan.verdict() == EstatePlan.Verdict.INVALID) {
            throw new InvalidSearchException(plan.marks());
        }
        if (plan.verdict() == EstatePlan.Verdict.OVER_BUDGET) {
            throw new CostRefusedException(
                    plan.marks().stream()
                            .filter(m -> QueryPlanner.OVER_BUDGET.equals(m.code()))
                            .map(QueryMark::message)
                            .findFirst()
                            .orElse("This search reads more than one search may."),
                    plan.estimate().messages() == null ? 0 : plan.estimate().messages(),
                    plan.budget().costCeiling(),
                    plan.fixes().isEmpty()
                            ? "Narrow the search."
                            : plan.fixes().getFirst().label() + ".",
                    plan.fixes());
        }
        if (tail && !plan.tail().allowed()) {
            throw new TailTooWideException(plan.tail());
        }
        return plan;
    }

    /** The clusters the plan reads, each with whether the caller may see clear values there; on the request thread. */
    public Map<UUID, Boolean> clearAccess(EstatePlan plan) {
        Map<UUID, Boolean> clear = new LinkedHashMap<>();
        for (ClusterPlan cluster : plan.clusters()) {
            clear.put(
                    cluster.cluster().id(),
                    governance.clearAccess(cluster.cluster().id(), plan.ast().subscriptionPattern()));
        }
        return clear;
    }

    // ---- findings ---------------------------------------------------------------

    private List<QueryMark> maskedMarks(EstatePlan plan) {
        String field = governance.maskedField(plan.ast());
        if (field == null) {
            return List.of();
        }
        Map<UUID, String> clusters = new LinkedHashMap<>();
        for (ScopedCluster cluster : plan.scope().searched()) {
            clusters.put(cluster.id(), cluster.name());
        }
        try {
            governance.guardEach(clusters, plan.ast());
            return List.of();
        } catch (GovernanceRefusedException e) {
            QueryMark.Range where =
                    plan.clauses() == null ? null : plan.clauses().where();
            QueryMark.Range range =
                    where == null ? new QueryMark.Range(0, plan.ast().text().length()) : where;
            return List.of(QueryMark.error(MASKED_FIELD, e.getMessage(), range, List.of()));
        }
    }

    private static String firstCluster(EstatePlan plan) {
        return plan.scope().searched().isEmpty()
                ? null
                : plan.scope().searched().getFirst().name();
    }

    private static EstatePlan invalid(EstatePlan plan, List<QueryMark> extra) {
        List<QueryMark> marks = new ArrayList<>(plan.marks());
        marks.addAll(extra);
        return new EstatePlan(
                plan.ast(),
                EstatePlan.Verdict.INVALID,
                List.copyOf(marks),
                plan.scope(),
                plan.time(),
                plan.clusters(),
                plan.estimate(),
                plan.budget(),
                plan.fixes(),
                plan.tail(),
                plan.clauses());
    }

    /** The place a refusal sits, or the whole text when the stage that refused did not place it. */
    private static QueryMark markOf(SqlSyntaxException e, String text) {
        if (e.mark() != null) {
            return e.mark();
        }
        return QueryMark.error("SYNTAX", e.getMessage(), new QueryMark.Range(0, text.length()), List.of());
    }
}
