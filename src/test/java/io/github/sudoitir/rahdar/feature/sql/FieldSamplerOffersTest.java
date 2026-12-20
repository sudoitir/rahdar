package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sql.FieldSampler.Item;
import io.github.sudoitir.rahdar.feature.sql.FieldSampler.Kind;
import io.github.sudoitir.rahdar.feature.sql.FieldSampler.Request;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.MessageContent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * What the editor is offered for each kind of word, where it was seen, how long a read is reused, and what a failed
 * read does to the answer.
 */
class FieldSamplerOffersTest {

    private static final UUID EU = UUID.randomUUID();
    private static final UUID US = UUID.randomUUID();
    private static final Instant START = Instant.parse("2026-12-19T12:00:00Z");

    private final QueryScopeResolver scopes = mock(QueryScopeResolver.class);
    private final QueryPlanner planner = mock(QueryPlanner.class);
    private final BrokerQueryExecutor brokers = mock(BrokerQueryExecutor.class);
    private final IndexQueryExecutor index = mock(IndexQueryExecutor.class);
    private final SqlGovernance governance = mock(SqlGovernance.class);
    private final AuditService audit = mock(AuditService.class);
    private final QueryPlan plan = mock(QueryPlan.class);
    private final List<Row> rows = new ArrayList<>();
    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final List<ScopedCluster> readable = new ArrayList<>();

    @BeforeEach
    void setUp() {
        readable.add(new ScopedCluster(EU, "orders-eu", "artemis"));
        when(scopes.resolve(any()))
                .thenAnswer(i -> new QueryScopeResolver.Scope(
                        QueryScopeResolver.Kind.ALL, List.copyOf(readable), List.of(), 0, List.of()));
        when(plan.resolvedSource()).thenReturn(QueryAst.Source.BROKER);
        when(planner.plan(any(), any())).thenReturn(plan);
        when(brokers.execute(any(), any(), any())).thenAnswer(i -> {
            BrokerQueryExecutor.Sink sink = i.getArgument(2);
            rows.forEach(sink::row);
            return new QueryResult(List.of(), List.of(), List.of(), List.of());
        });
        when(governance.clearAccess(any(), any())).thenReturn(true);
        when(governance.governContent(any(), any(), anyBoolean(), any())).thenAnswer(i -> {
            MessageContent content = i.getArgument(3);
            return new GovernedMessage(
                    content.headers(),
                    new HashMap<>(content.properties()),
                    content.body(),
                    List.of(),
                    List.of(),
                    Map.of(),
                    1);
        });
    }

    private FieldSampler sampler() {
        SqlProperties properties = new SqlProperties(
                50,
                50_000,
                2_000,
                250_000,
                Duration.ofSeconds(30),
                2,
                Duration.ofSeconds(5),
                Duration.ofSeconds(1),
                4,
                3,
                1_000,
                120,
                50,
                Duration.ofMinutes(30),
                Duration.ofDays(30),
                200,
                10,
                Duration.ofSeconds(60),
                Duration.ofMinutes(15));
        Clock clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        return new FieldSampler(
                scopes,
                new SqlQueryParser(),
                planner,
                brokers,
                index,
                governance,
                audit,
                mock(ActorResolver.class),
                properties,
                clock);
    }

    private static Row row(
            String destination,
            String correlationId,
            String userId,
            String body,
            boolean binary,
            Map<String, Object> props) {
        return new Row(
                UUID.randomUUID(),
                "n1",
                destination,
                destination,
                1,
                3,
                true,
                4,
                START.toEpochMilli(),
                0,
                10,
                null,
                correlationId,
                null,
                userId,
                null,
                body,
                false,
                binary,
                null,
                props,
                QueryAst.Source.BROKER,
                null,
                null,
                null,
                null);
    }

    private static List<String> labels(FieldSampler.Answer answer) {
        return answer.items().stream().map(Item::label).toList();
    }

    @Test
    void aHeaderIsOfferedOnlyWhereSomeMessageCarriesIt() {
        rows.add(row("orders", "c-1", "u-1", "{}", false, Map.of()));

        FieldSampler.Answer answer = sampler().complete(new Request("orders", null, Kind.HEADER, null, ""));

        assertThat(labels(answer)).containsExactly("correlationId", "userId");
        assertThat(answer.sampled()).isEqualTo(1);
        assertThat(answer.items().getFirst().detail()).isEqualTo("in orders-eu");
    }

    @Test
    void aPropertyNameIsOfferedForEveryPropertyAMessageCarriesAndFollowsThePrefixWhateverItsCase() {
        rows.add(row("orders", null, null, "{}", false, Map.of("Region", "eu", "tenant", "a")));

        FieldSampler sampler = sampler();

        assertThat(labels(sampler.complete(new Request("orders", null, Kind.PROPERTY, null, ""))))
                .containsExactlyInAnyOrder("Region", "tenant");
        assertThat(labels(sampler.complete(new Request("orders", null, Kind.PROPERTY, null, "reg"))))
                .containsExactly("Region");
    }

    @Test
    void aJsonPathIsOfferedForEveryLeafOfTheBodyDownToAFixedDepthAndThreeArrayItems() {
        rows.add(row(
                "orders",
                null,
                null,
                "{\"id\":1,\"customer\":{\"name\":\"a\",\"address\":{\"city\":\"x\",\"geo\":{\"lat\":{\"deg\":1}}}},"
                        + "\"lines\":[{\"sku\":\"s\"},2,3,4]}",
                false,
                Map.of()));

        FieldSampler.Answer answer = sampler().complete(new Request("orders", null, Kind.JSON_PATH, null, ""));

        assertThat(labels(answer))
                .contains("id", "customer.name", "customer.address.city", "lines.0.sku", "lines.1", "lines.2")
                .doesNotContain("lines.3", "customer.address.geo.lat.deg");
    }

    @Test
    void aBodyThatIsBinaryBlankOrNotJsonOffersNoPath() {
        rows.add(row("orders", null, null, "e30=", true, Map.of()));
        rows.add(row("orders", null, null, "  ", false, Map.of()));
        rows.add(row("orders", null, null, "not json", false, Map.of()));
        rows.add(row("orders", null, null, null, false, Map.of()));

        assertThat(sampler()
                        .complete(new Request("orders", null, Kind.JSON_PATH, null, ""))
                        .items())
                .isEmpty();
    }

    @Test
    void theValuesOfAHeaderAHeaderAPropertyAndAJsonPathAreOffered() {
        rows.add(row(
                "orders",
                "c-1",
                null,
                "{\"a\":{\"b\":\"deep\"},\"list\":[\"first\"],\"obj\":{}}",
                false,
                Map.of("tenant", 7)));
        FieldSampler sampler = sampler();

        assertThat(labels(sampler.complete(new Request("orders", null, Kind.VALUE, "correlationId", ""))))
                .containsExactly("c-1");
        assertThat(labels(sampler.complete(new Request("orders", null, Kind.VALUE, "props.tenant", ""))))
                .containsExactly("7");
        assertThat(labels(sampler.complete(new Request("orders", null, Kind.VALUE, "body->>'a.b'", ""))))
                .containsExactly("deep");
        assertThat(labels(sampler.complete(new Request("orders", null, Kind.VALUE, "body->>'list.0'", ""))))
                .containsExactly("first");
        assertThat(sampler.complete(new Request("orders", null, Kind.VALUE, "body->>'obj'", ""))
                        .items())
                .isEmpty();
        assertThat(sampler.complete(new Request("orders", null, Kind.VALUE, "body->>'a.missing'", ""))
                        .items())
                .isEmpty();
        assertThat(sampler.complete(new Request("orders", null, Kind.VALUE, "props.absent", ""))
                        .items())
                .isEmpty();
        assertThat(sampler.complete(new Request("orders", null, Kind.VALUE, "userId", ""))
                        .items())
                .isEmpty();
        assertThat(sampler.complete(new Request("orders", null, Kind.VALUE, null, ""))
                        .items())
                .isEmpty();
    }

    @Test
    void aValueLongerThanTheBoundIsCutToIt() {
        rows.add(row("orders", "x".repeat(FieldSampler.MAX_VALUE_CHARS + 100), null, "{}", false, Map.of()));

        FieldSampler.Answer answer = sampler().complete(new Request("orders", null, Kind.VALUE, "correlationId", ""));

        assertThat(answer.items().getFirst().label()).hasSize(FieldSampler.MAX_VALUE_CHARS);
    }

    @Test
    void whatIsOfferedIsBoundedBothPerSampleAndPerAnswer() {
        for (int i = 0; i < 80; i++) {
            rows.add(row("orders", "c-" + i, null, "{}", false, Map.of()));
        }

        FieldSampler.Answer answer = sampler().complete(new Request("orders", null, Kind.VALUE, "correlationId", ""));

        assertThat(answer.items()).hasSize(FieldSampler.MAX_VALUES);
        assertThat(answer.items()).extracting(Item::label).doesNotHaveDuplicates();
    }

    @Test
    void aValueSeenOnTwoClustersIsOfferedOnceAndNamesBoth() {
        readable.add(new ScopedCluster(US, "orders-us", "kafka"));
        rows.add(row("orders", "c-1", null, "{}", false, Map.of()));

        FieldSampler.Answer answer = sampler().complete(new Request("orders", null, Kind.VALUE, "correlationId", ""));

        assertThat(answer.clusters()).isEqualTo(2);
        assertThat(answer.items())
                .singleElement()
                .satisfies(i -> assertThat(i.detail()).isEqualTo("in orders-eu, orders-us"));
    }

    @Test
    void onlyTheClustersAskedForAreSampled() {
        readable.add(new ScopedCluster(US, "orders-us", "kafka"));
        rows.add(row("orders", "c-1", null, "{}", false, Map.of()));

        FieldSampler.Answer answer =
                sampler().complete(new Request("orders", List.of(US), Kind.VALUE, "correlationId", ""));

        assertThat(answer.clusters()).isEqualTo(1);
        assertThat(answer.items().getFirst().detail()).isEqualTo("in orders-us");
        verify(planner).plan(eq(US), any());
        verify(planner, never()).plan(eq(EU), any());
    }

    @Test
    void aSampleIsReusedUntilItsTimeIsUpAndThenReadAgain() {
        rows.add(row("orders", "c-1", null, "{}", false, Map.of()));
        FieldSampler sampler = sampler();
        Request request = new Request("orders", null, Kind.VALUE, "correlationId", "");

        sampler.complete(request);
        now.set(START.plusSeconds(30));
        sampler.complete(request);
        verify(brokers, times(1)).execute(any(), any(), any());

        now.set(START.plusSeconds(61));
        sampler.complete(request);
        verify(brokers, times(2)).execute(any(), any(), any());
    }

    @Test
    void aClusterThatCannotBeReadIsAuditedAsFailedAndLeftOutOfTheAnswerWithoutCachingTheFailure() {
        readable.add(new ScopedCluster(US, "orders-us", "kafka"));
        rows.add(row("orders", "c-1", null, "{}", false, Map.of()));
        when(planner.plan(eq(EU), any())).thenThrow(new IllegalStateException("broker down"));
        FieldSampler sampler = sampler();
        Request request = new Request("orders", null, Kind.VALUE, "correlationId", "");

        FieldSampler.Answer answer = sampler.complete(request);

        assertThat(answer.items())
                .singleElement()
                .satisfies(i -> assertThat(i.detail()).isEqualTo("in orders-us"));
        assertThat(answer.clusters()).isEqualTo(2);
        verify(audit).fail(any(), eq("broker down"));
        assertThat(sampler.cached()).isEqualTo(1);
    }

    @Test
    void aSearchOverTheIndexIsSampledFromTheIndexNotTheBrokers() {
        when(plan.resolvedSource()).thenReturn(QueryAst.Source.INDEX);
        when(index.execute(any(), any(), any())).thenAnswer(i -> {
            BrokerQueryExecutor.Sink sink = i.getArgument(2);
            sink.row(row("orders", "c-idx", null, "{}", false, Map.of()));
            return new QueryResult(List.of(), List.of(), List.of(), List.of());
        });

        FieldSampler.Answer answer = sampler().complete(new Request("orders", null, Kind.VALUE, "correlationId", ""));

        assertThat(labels(answer)).containsExactly("c-idx");
        verify(brokers, never()).execute(any(), any(), any());
    }

    @Test
    void aRegexPatternIsPassedThroughAndAQuoteInAPatternIsEscaped() {
        rows.add(row("orders", "c-1", null, "{}", false, Map.of()));
        FieldSampler sampler = sampler();

        assertThat(sampler.complete(new Request("regex('^ord.*')", null, Kind.VALUE, "correlationId", ""))
                        .items())
                .hasSize(1);
        assertThat(sampler.complete(new Request("we\"ird", null, Kind.VALUE, "correlationId", ""))
                        .items())
                .hasSize(1);
        assertThat(sampler.complete(new Request(null, null, Kind.VALUE, "correlationId", null))
                        .items())
                .hasSize(1);
    }
}
