package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.Budget;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.ClusterPlan;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.Estimate;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.Scope;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.Tail;
import io.github.sudoitir.rahdar.feature.sql.EstatePlan.Verdict;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.Clauses;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Edit;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Fix;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Range;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.Kind;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * Turning a text into a plan the caller may run: {@code plan} reports every problem as a finding for the editor, and
 * {@code prepare} refuses with the exception that names the same finding.
 */
class SqlSearchServiceTest {

    private static final String TEXT = "SELECT * FROM q WHERE props.secret = 'x'";
    private static final ScopedCluster EU = new ScopedCluster(UUID.randomUUID(), "eu-prod", "artemis");
    private static final Budget BUDGET = new Budget(50, 1000, 100, 5_000, 30_000, 2);
    private static final Tail OPEN_TAIL = new Tail(true, null, null);

    private final SqlQueryParser parser = new SqlQueryParser();
    private final QueryScopeResolver scopes = mock(QueryScopeResolver.class);
    private final QueryPlanner planner = mock(QueryPlanner.class);
    private final SqlGovernance governance = mock(SqlGovernance.class);
    private final SqlSearchService service = new SqlSearchService(parser, scopes, planner, governance);

    private EstatePlan planFor(
            String text, Verdict verdict, List<QueryMark> marks, Tail tail, List<Fix> fixes, Estimate estimate) {
        QueryAst ast = parser.parse(text);
        Scope scope = new Scope(Kind.ALL, null, List.of(EU), List.of(), 0, 0, List.of());
        return new EstatePlan(
                ast,
                verdict,
                marks,
                scope,
                null,
                List.of(),
                estimate,
                BUDGET,
                fixes,
                tail,
                new Clauses(null, null, new Range(16, 34), null, null, null));
    }

    private EstatePlan okPlan() {
        return planFor(TEXT, Verdict.OK, List.of(), OPEN_TAIL, List.of(), Estimate.of(10));
    }

    private void plannerReturns(EstatePlan plan) {
        when(scopes.resolve(any())).thenReturn(null);
        when(planner.planEstate(any(), any())).thenReturn(plan);
    }

    @Test
    void aTextThatDoesNotParseIsReportedWhereTheParserPlacedIt() {
        var invalid = (SqlSearchService.Planned.Invalid) service.plan("SELEKT nonsense");

        assertThat(invalid.text()).isEqualTo("SELEKT nonsense");
        assertThat(invalid.marks()).hasSize(1);
        assertThat(invalid.marks().getFirst().range().to()).isPositive();
    }

    @Test
    void aSyntaxErrorTheParserDidNotPlaceIsOneFindingOverTheWholeText() {
        SqlQueryParser unplaced = mock(SqlQueryParser.class);
        when(unplaced.parse(any())).thenThrow(new SqlSyntaxException("Nothing to search."));

        var invalid = (SqlSearchService.Planned.Invalid)
                new SqlSearchService(unplaced, scopes, planner, governance).plan("oops");

        assertThat(invalid.marks().getFirst().code()).isEqualTo("SYNTAX");
        assertThat(invalid.marks().getFirst().message()).isEqualTo("Nothing to search.");
        assertThat(invalid.marks().getFirst().range()).isEqualTo(new Range(0, 4));
    }

    @Test
    void aValidTextIsPlannedWithoutContactingAnyBroker() {
        EstatePlan plan = okPlan();
        plannerReturns(plan);

        var planned = (SqlSearchService.Planned.Valid) service.plan(TEXT);

        assertThat(planned.plan()).isSameAs(plan);
    }

    @Test
    void aMaskedFieldTurnsThePlanInvalidWithAFindingOnTheWhereClause() {
        plannerReturns(okPlan());
        when(governance.maskedField(any())).thenReturn("secret");
        doThrow(new GovernanceRefusedException("secret", "eu-prod"))
                .when(governance)
                .guardEach(any(), any());

        var planned = (SqlSearchService.Planned.Valid) service.plan(TEXT);

        assertThat(planned.plan().verdict()).isEqualTo(Verdict.INVALID);
        assertThat(planned.plan().marks()).hasSize(1);
        QueryMark mark = planned.plan().marks().getFirst();
        assertThat(mark.code()).isEqualTo("MASKED_FIELD");
        assertThat(mark.range()).isEqualTo(new Range(16, 34));
        assertThat(mark.message()).contains("secret").contains("message:clear");
    }

    @Test
    void aMaskedFieldWithNoPlacedWhereClauseIsMarkedOverTheWholeText() {
        EstatePlan noClauses = new EstatePlan(
                parser.parse(TEXT),
                Verdict.OK,
                List.of(),
                okPlan().scope(),
                null,
                List.of(),
                Estimate.of(1),
                BUDGET,
                List.of(),
                OPEN_TAIL,
                null);
        plannerReturns(noClauses);
        when(governance.maskedField(any())).thenReturn("secret");
        doThrow(new GovernanceRefusedException("secret")).when(governance).guardEach(any(), any());

        var planned = (SqlSearchService.Planned.Valid) service.plan(TEXT);

        assertThat(planned.plan().marks().getFirst().range()).isEqualTo(new Range(0, TEXT.length()));
    }

    @Test
    void aMaskedFieldCallerWithClearAccessOnEveryClusterGetsThePlanAsItIs() {
        EstatePlan plan = okPlan();
        plannerReturns(plan);
        when(governance.maskedField(any())).thenReturn("secret");

        var planned = (SqlSearchService.Planned.Valid) service.plan(TEXT);

        assertThat(planned.plan()).isSameAs(plan);
        verify(governance).guardEach(eq(Map.of(EU.id(), "eu-prod")), any());
    }

    @Test
    void prepareReturnsAPlanThatMayRun() {
        EstatePlan plan = okPlan();
        plannerReturns(plan);

        assertThat(service.prepare(TEXT, false)).isSameAs(plan);
        assertThat(service.prepare(TEXT, true)).isSameAs(plan);
    }

    @Test
    void prepareRefusesAMaskedFieldNamingTheFieldAndTheFirstCluster() {
        plannerReturns(okPlan());
        when(governance.maskedField(any())).thenReturn("secret");
        doThrow(new GovernanceRefusedException("secret", "eu-prod"))
                .when(governance)
                .guardEach(any(), any());

        assertThatThrownBy(() -> service.prepare(TEXT, false))
                .isInstanceOfSatisfying(GovernanceRefusedException.class, e -> {
                    assertThat(e.field()).isEqualTo("secret");
                    assertThat(e.cluster()).isEqualTo("eu-prod");
                    assertThat(e.marks()).extracting(QueryMark::code).containsExactly("MASKED_FIELD");
                });
    }

    @Test
    void prepareRefusesAPlanTheCallerCannotSearchWithItsFindings() {
        QueryMark finding = QueryMark.error("UNKNOWN_CLUSTER", "No cluster called x.", new Range(0, 1), List.of());
        plannerReturns(planFor(TEXT, Verdict.INVALID, List.of(finding), OPEN_TAIL, List.of(), Estimate.of(1)));

        assertThatThrownBy(() -> service.prepare(TEXT, false))
                .isInstanceOfSatisfying(
                        InvalidSearchException.class, e -> assertThat(e.marks()).containsExactly(finding));
    }

    @Test
    void prepareRefusesAnOverBudgetPlanWithTheEstimateTheCeilingAndTheFirstFix() {
        Fix fix = new Fix("Add a time bound", List.of(new Edit(0, 0, "")));
        plannerReturns(planFor(TEXT, Verdict.OVER_BUDGET, List.of(), OPEN_TAIL, List.of(fix), Estimate.of(90_000)));

        assertThatThrownBy(() -> service.prepare(TEXT, false)).isInstanceOfSatisfying(CostRefusedException.class, e -> {
            assertThat(e.estimate()).isEqualTo(90_000);
            assertThat(e.ceiling()).isEqualTo(5_000);
            assertThat(e.hint()).isEqualTo("Add a time bound.");
            assertThat(e.fixes()).containsExactly(fix);
        });
    }

    @Test
    void aSearchOfTooManyQueuesIsRefusedForThatAndNotForItsMessages() {
        QueryMark tooMany = new QueryMark(
                QueryMark.Severity.WARNING,
                "OVER_BUDGET",
                "This search reads 81 queues; one search reads at most 50.",
                new Range(0, 1),
                List.of());
        plannerReturns(planFor(TEXT, Verdict.OVER_BUDGET, List.of(tooMany), OPEN_TAIL, List.of(), Estimate.of(1_200)));

        assertThatThrownBy(() -> service.prepare(TEXT, false))
                .isInstanceOf(CostRefusedException.class)
                .hasMessage("This search reads 81 queues; one search reads at most 50. Narrow the search.");
    }

    @Test
    void anOverBudgetPlanWithNoKnownEstimateOrFixSaysToNarrowTheSearch() {
        plannerReturns(
                planFor(TEXT, Verdict.OVER_BUDGET, List.of(), OPEN_TAIL, List.of(), Estimate.unknown("no snapshot")));

        assertThatThrownBy(() -> service.prepare(TEXT, false)).isInstanceOfSatisfying(CostRefusedException.class, e -> {
            assertThat(e.estimate()).isZero();
            assertThat(e.hint()).isEqualTo("Narrow the search.");
        });
    }

    @Test
    void aTailIsRefusedOnASearchTooWideToFollowButARunIsNot() {
        Tail wide = new Tail(false, "Too many queues.", null);
        plannerReturns(planFor(TEXT, Verdict.OK, List.of(), wide, List.of(), Estimate.of(1)));

        assertThat(service.prepare(TEXT, false)).isNotNull();
        assertThatThrownBy(() -> service.prepare(TEXT, true))
                .isInstanceOfSatisfying(
                        TailTooWideException.class, e -> assertThat(e.reason()).isEqualTo("Too many queues."));
    }

    @Test
    void aTextThatDoesNotParseIsRefusedByPrepare() {
        assertThatThrownBy(() -> service.prepare("SELEKT nonsense", false)).isInstanceOf(SqlSyntaxException.class);
    }

    @Test
    void aContinuationPlansTheWindowItsFirstRunHad() {
        plannerReturns(okPlan());
        String relative = "SELECT * FROM q WHERE timestamp > now() - interval '1 hour'";
        Instant pinned = Instant.now().minus(Duration.ofMinutes(10));

        service.prepare(relative, false, pinned);

        ArgumentCaptor<QueryAst> planned = ArgumentCaptor.forClass(QueryAst.class);
        verify(planner).planEstate(planned.capture(), any());
        var compare = (Predicate.Compare) planned.getValue().where();
        Duration reach = ((Literal.RelativeTime) compare.value()).before();
        assertThat(reach).isBetween(Duration.ofMinutes(70), Duration.ofMinutes(71));
    }

    @Test
    void clearAccessIsWorkedOutPerClusterOfThePlan() {
        UUID other = UUID.randomUUID();
        ClusterPlan eu = new ClusterPlan(
                EU, EstatePlan.Source.BROKER, List.of(), List.of(), List.of(), null, null, List.of(), null);
        ClusterPlan us = new ClusterPlan(
                new ScopedCluster(other, "us", "kafka"),
                EstatePlan.Source.INDEX,
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                List.of(),
                null);
        EstatePlan plan = new EstatePlan(
                parser.parse("SELECT * FROM 'q.*'"),
                Verdict.OK,
                List.of(),
                okPlan().scope(),
                null,
                List.of(eu, us),
                Estimate.of(1),
                BUDGET,
                List.of(),
                OPEN_TAIL,
                null);
        when(governance.clearAccess(eq(EU.id()), any())).thenReturn(true);
        when(governance.clearAccess(eq(other), any())).thenReturn(false);

        Map<UUID, Boolean> clear = service.clearAccess(plan);

        assertThat(clear)
                .containsEntry(EU.id(), true)
                .containsEntry(other, false)
                .hasSize(2);
    }
}
