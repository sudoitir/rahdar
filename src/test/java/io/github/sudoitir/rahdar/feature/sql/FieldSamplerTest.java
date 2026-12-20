package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.MessageContent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FieldSamplerTest {

    private static final UUID EU = UUID.randomUUID();
    private static final UUID US = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-19T12:00:00Z");

    private final QueryScopeResolver scopes = mock(QueryScopeResolver.class);
    private final QueryPlanner planner = mock(QueryPlanner.class);
    private final BrokerQueryExecutor brokers = mock(BrokerQueryExecutor.class);
    private final SqlGovernance governance = mock(SqlGovernance.class);
    private final AuditService audit = mock(AuditService.class);
    private final AtomicBoolean clear = new AtomicBoolean();
    private final List<ScopedCluster> readable = new ArrayList<>();

    @BeforeEach
    void setUp() {
        readable.add(new ScopedCluster(EU, "orders-eu", "artemis"));
        when(scopes.resolve(any()))
                .thenAnswer(i -> new QueryScopeResolver.Scope(
                        QueryScopeResolver.Kind.ALL, List.copyOf(readable), List.of(), 0, List.of()));
        QueryPlan plan = mock(QueryPlan.class);
        when(plan.resolvedSource()).thenReturn(QueryAst.Source.BROKER);
        when(planner.plan(any(), any())).thenReturn(plan);
        when(brokers.execute(any(), any(), any())).thenAnswer(i -> {
            BrokerQueryExecutor.Sink sink = i.getArgument(2);
            sink.row(row("alice@example.com"));
            return new QueryResult(List.of(), List.of(), List.of(), List.of());
        });
        when(governance.clearAccess(any(), any())).thenAnswer(i -> clear.get());
        when(governance.governContent(any(), any(), eq(true), any())).thenAnswer(i -> served(i.getArgument(3), false));
        when(governance.governContent(any(), any(), eq(false), any())).thenAnswer(i -> served(i.getArgument(3), true));
    }

    private static GovernedMessage served(MessageContent content, boolean mask) {
        Map<String, Object> properties = new java.util.HashMap<>(content.properties());
        if (mask) {
            properties.replaceAll((k, v) -> "••••");
        }
        return new GovernedMessage(content.headers(), properties, content.body(), List.of(), List.of(), Map.of(), 1);
    }

    private FieldSampler sampler(int entries) {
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
                entries,
                Duration.ofSeconds(60),
                Duration.ofMinutes(15));
        return new FieldSampler(
                scopes,
                new SqlQueryParser(),
                planner,
                brokers,
                mock(IndexQueryExecutor.class),
                governance,
                audit,
                mock(ActorResolver.class),
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static FieldSampler.Request values(String prefix) {
        return new FieldSampler.Request("orders.*", null, FieldSampler.Kind.VALUE, "props.email", prefix);
    }

    @Test
    void aCallerWithoutClearAccessGetsTheValueMaskedEvenAfterAnotherSampledItInClear() {
        FieldSampler sampler = sampler(10);
        clear.set(true);
        FieldSampler.Answer asClear = sampler.complete(values(""));
        assertThat(asClear.items()).singleElement().satisfies(i -> {
            assertThat(i.label()).isEqualTo("alice@example.com");
            assertThat(i.masked()).isFalse();
        });

        clear.set(false);
        FieldSampler.Answer asMasked = sampler.complete(values(""));

        assertThat(asMasked.items()).singleElement().satisfies(i -> {
            assertThat(i.label()).isEqualTo("••••");
            assertThat(i.masked()).isTrue();
        });
        // The second answer came from the cache: one read, never one per caller.
        verify(brokers, times(1)).execute(any(), any(), any());
    }

    @Test
    void aLogRecordsKeyIsNotOfferedAsAPropertyName() {
        doAnswer(i -> {
                    BrokerQueryExecutor.Sink sink = i.getArgument(2);
                    sink.row(logRow());
                    return new QueryResult(List.of(), List.of(), List.of(), List.of());
                })
                .when(brokers)
                .execute(any(), any(), any());
        clear.set(true);

        FieldSampler.Answer answer = sampler(10)
                .complete(new FieldSampler.Request("orders.*", null, FieldSampler.Kind.PROPERTY, "props.", ""));

        assertThat(answer.items()).extracting(FieldSampler.Item::label).doesNotContain("record_key", "record_offset");
    }

    @Test
    void aValueGovernanceReturnsNothingForIsDroppedForACallerWithoutClearAccess() {
        doAnswer(i -> {
                    MessageContent content = i.getArgument(3);
                    return new GovernedMessage(
                            content.headers(), Map.of(), content.body(), List.of(), List.of(), Map.of(), 1);
                })
                .when(governance)
                .governContent(any(), any(), eq(false), any());
        clear.set(false);

        FieldSampler.Answer answer = sampler(10).complete(values(""));

        assertThat(answer.items()).isEmpty();
    }

    @Test
    void aPrefixCannotProbeAValueTheCallerSeesMasked() {
        FieldSampler sampler = sampler(10);

        assertThat(sampler.complete(values("alice")).items()).isEmpty();
        assertThat(sampler.complete(values("••")).items()).hasSize(1);
    }

    @Test
    void accessIsCheckedAgainOnEveryRequestSoAClusterLostIsNotAnswered() {
        FieldSampler sampler = sampler(10);
        clear.set(true);
        assertThat(sampler.complete(values("")).clusters()).isEqualTo(1);

        readable.clear();
        FieldSampler.Answer after = sampler.complete(values(""));

        assertThat(after.items()).isEmpty();
        assertThat(after.clusters()).isZero();
    }

    @Test
    void theCacheEvictsAtItsBound() {
        FieldSampler sampler = sampler(2);
        clear.set(true);
        for (String field : List.of("props.a", "props.b", "props.c")) {
            sampler.complete(new FieldSampler.Request("orders.*", null, FieldSampler.Kind.VALUE, field, ""));
        }

        assertThat(sampler.cached()).isEqualTo(2);
    }

    @Test
    void eachReadOfTheBrokersIsAuditedAndAHitIsNot() {
        FieldSampler sampler = sampler(10);
        clear.set(true);
        sampler.complete(values(""));
        sampler.complete(values(""));

        verify(audit, times(1)).begin(any(), eq("sql.sample"), any(), any(), any(), any(), any(), eq(false));
        verify(audit, never()).fail(any(), any());
    }

    private static Row logRow() {
        Row base = row("alice@example.com");
        return new Row(
                base.nodeId(),
                base.nodeName(),
                base.subscription(),
                base.destination(),
                base.messageId(),
                base.messageType(),
                base.durable(),
                base.priority(),
                base.timestamp(),
                base.expiration(),
                base.size(),
                base.jmsType(),
                base.correlationId(),
                base.groupId(),
                base.userId(),
                base.replyTo(),
                base.body(),
                base.bodyTruncated(),
                base.bodyBase64(),
                base.bodyCompression(),
                Map.of("partition", 1L),
                base.source(),
                null,
                null,
                null,
                null,
                "orders.log",
                null,
                null,
                "ORD-1");
    }

    private static Row row(String email) {
        return new Row(
                UUID.randomUUID(),
                "n1",
                "orders.new",
                "orders.new",
                1,
                3,
                true,
                4,
                NOW.toEpochMilli(),
                0,
                10,
                null,
                null,
                null,
                null,
                null,
                "{}",
                false,
                false,
                null,
                Map.of("email", email),
                QueryAst.Source.BROKER,
                null,
                null,
                null,
                null);
    }
}
