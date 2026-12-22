package io.github.sudoitir.rahdar.feature.estate.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.estate.EstateOverviewService;
import io.github.sudoitir.rahdar.feature.estate.mcp.EstateMcpTools.EstateOverviewResult;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Attention;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ChangesState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.ClusterRow;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetterState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.DeadLetters;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EnvironmentRef;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.EstateAccuracy;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FiringState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FiringTotal;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FlowRate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Freshness;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.FreshnessState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.HealthCounts;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Measure;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodeCount;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.NodeTotals;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Overview;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Rate;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RatePoint;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RateState;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.RecentChanges;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Stalled;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.SystemGroup;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TopBacklogs;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.Totals;
import io.github.sudoitir.rahdar.feature.estate.web.EstateViews.TroubledSubscriptions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterHealth;
import io.github.sudoitir.rahdar.platform.clusters.ClusterReach;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.SystemView;
import io.modelcontextprotocol.spec.McpSchema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

/** The tool returns what the REST overview does, without the series, and fails as the other tools do. */
class EstateMcpToolsTest {

    private static final Instant AT = Instant.parse("2026-12-02T10:00:00Z");

    private static ClusterRow row() {
        return new ClusterRow(
                UUID.randomUUID(),
                "prod",
                null,
                ClusterHealth.Level.OK,
                null,
                List.of(),
                0,
                ClusterReach.ReachState.REACHABLE,
                AT,
                new Freshness(AT, FreshnessState.LIVE, null),
                new NodeCount(2, 2),
                new Measure(10L, EstateAccuracy.EXACT, null),
                new Measure(1L, EstateAccuracy.EXACT, null),
                2L,
                3,
                new Rate(RateState.OK, null, 3600, 120, List.of(new RatePoint(AT, 1.0), new RatePoint(AT, 2.0))),
                new DeadLetters(DeadLetterState.OK, 0L, null, null),
                0,
                null,
                false,
                new FlowRate(1.0, RateState.OK, null, false),
                new FlowRate(1.0, RateState.OK, null, false),
                List.of());
    }

    private static Overview overview() {
        Measure m = new Measure(10L, EstateAccuracy.EXACT, null);
        return new Overview(
                AT,
                false,
                List.of(),
                new Totals(
                        1,
                        new HealthCounts(1, 0, 0, 0, 0, 0),
                        new NodeTotals(2, 2, EstateAccuracy.EXACT, null),
                        m,
                        m,
                        m,
                        m,
                        m,
                        new FiringTotal(FiringState.OK, 0L, 0, null)),
                List.of(new SystemGroup(new SystemView("artemis", "Apache ActiveMQ Artemis"), List.of(row()))),
                0,
                List.of(new EnvironmentRef(UUID.randomUUID(), "prod")),
                new Attention(List.of(), 0),
                new TopBacklogs(List.of(), 0),
                new Stalled(List.of(), 0),
                new RecentChanges(ChangesState.OK, null, List.of()),
                true,
                true,
                new TroubledSubscriptions(List.of(), 0));
    }

    @Test
    void theResultHoldsTheClustersAndTotalsWithoutRatePoints() {
        EstateOverviewService service = mock(EstateOverviewService.class);
        when(service.overview()).thenReturn(overview());

        McpSchema.CallToolResult result = new EstateMcpTools(service).estateOverview();

        assertThat(result.isError()).isNotEqualTo(true);
        EstateOverviewResult body = (EstateOverviewResult) result.structuredContent();
        assertThat(body.totals().clusters()).isEqualTo(1);
        assertThat(body.totals().health().ok()).isEqualTo(1);
        assertThat(body.environments()).extracting(EnvironmentRef::name).containsExactly("prod");
        ClusterRow shown = body.systems().getFirst().clusters().getFirst();
        assertThat(shown.rate().state()).isEqualTo(RateState.OK);
        assertThat(shown.rate().points()).isEmpty();
        assertThat(shown.name()).isEqualTo("prod");
    }

    @Test
    void aFailureIsAnErrorResultNotAnException() {
        EstateOverviewService service = mock(EstateOverviewService.class);
        when(service.overview()).thenThrow(new AccessDeniedException("no"));

        McpSchema.CallToolResult result = new EstateMcpTools(service).estateOverview();

        assertThat(result.isError()).isTrue();
    }
}
