package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.messages.MessagePermissions;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A tail asks what the search asked, again at every poll, and as the operator stands now. */
class SqlTailAccessTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private final OperatorHandoff handoff = mock(OperatorHandoff.class);
    private final SqlGovernance governance = mock(SqlGovernance.class);
    private final SqlTailAccess access = new SqlTailAccess(handoff, governance);
    private final SqlQueryParser parser = new SqlQueryParser();

    private final Operator captured = operator();
    private final Operator live = operator();

    /** A team-only reader: no grant reaches the cluster, a team's pattern covers the queue. */
    private final AtomicBoolean teamCovers = new AtomicBoolean(true);

    private final AtomicBoolean seesCluster = new AtomicBoolean(true);
    private final AtomicBoolean clearCaptured = new AtomicBoolean(true);
    private final AtomicBoolean clearLive = new AtomicBoolean(true);
    private final AtomicReference<Operator> acting = new AtomicReference<>();

    private static Operator operator() {
        return new Operator(
                new RahdarPrincipal(USER, "ada", Set.of(), false), new Actor("ada", null, null, USER), null);
    }

    @BeforeEach
    void setUp() {
        when(handoff.stillSees(eq(captured), eq(CLUSTER))).thenAnswer(i -> seesCluster.get());
        when(handoff.stillHolds(eq(captured), eq(CLUSTER), eq(MessagePermissions.MESSAGE_READ)))
                .thenReturn(false);
        when(handoff.stillHoldsOnAll(
                        eq(captured),
                        eq(CLUSTER),
                        eq(ResourceType.SUBSCRIPTION),
                        eq("orders.*"),
                        eq(MessagePermissions.MESSAGE_READ)))
                .thenAnswer(i -> teamCovers.get());
        when(handoff.forUser(USER)).thenReturn(Optional.of(live));
        when(handoff.callAs(any(), any())).thenAnswer(i -> {
            acting.set(i.getArgument(0));
            Supplier<?> task = i.getArgument(1);
            return task.get();
        });
        when(governance.clearAccess(eq(CLUSTER), any()))
                .thenAnswer(i -> acting.get() == captured ? clearCaptured.get() : clearLive.get());
    }

    private QueryAst ast(String query) {
        return parser.parse(query);
    }

    @Test
    void aReaderWhoseTeamOwnsTheQueuesCanTailThoughNoGrantReachesTheCluster() {
        assertThat(access.mayRead(captured, CLUSTER, ast("SELECT * FROM \"orders.*\"")))
                .isTrue();
    }

    @Test
    void revokingTheTeamGrantDropsTheClusterAtTheNextPoll() {
        QueryAst ast = ast("SELECT * FROM \"orders.*\"");
        assertThat(access.mayRead(captured, CLUSTER, ast)).isTrue();

        teamCovers.set(false);

        assertThat(access.mayRead(captured, CLUSTER, ast)).isFalse();
    }

    @Test
    void aClusterThatIsNoLongerVisibleIsDropped() {
        seesCluster.set(false);

        assertThat(access.mayRead(captured, CLUSTER, ast("SELECT * FROM \"orders.*\"")))
                .isFalse();
    }

    @Test
    void aWithdrawnClearGrantIsSeenOnTheNextAsk() {
        QueryAst ast = ast("SELECT * FROM \"orders.*\"");
        assertThat(access.mayClear(captured, CLUSTER, ast)).isTrue();

        clearLive.set(false);

        assertThat(access.mayClear(captured, CLUSTER, ast)).isFalse();
    }

    @Test
    void clearAccessNeedsTheCapturedPrincipalToo() {
        clearCaptured.set(false);

        assertThat(access.mayClear(captured, CLUSTER, ast("SELECT * FROM \"orders.*\"")))
                .isFalse();
    }

    @Test
    void anAccountThatIsGoneHasNoClearAccess() {
        when(handoff.forUser(USER)).thenReturn(Optional.empty());

        assertThat(access.mayClear(captured, CLUSTER, ast("SELECT * FROM \"orders.*\"")))
                .isFalse();
    }
}
