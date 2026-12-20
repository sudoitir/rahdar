package io.github.sudoitir.rahdar.kernel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** The checks a long-running read repeats ask the principal as authenticated and the account as it stands now. */
class OperatorHandoffAccessTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();

    private final PermissionResolver perm = mock(PermissionResolver.class);

    @SuppressWarnings("unchecked")
    private final OperatorHandoff handoff =
            new OperatorHandoff(mock(ActorResolver.class), mock(UserAccounts.class), perm, mock(ObjectProvider.class));

    private final RahdarPrincipal captured = new RahdarPrincipal(USER, "ada", Set.of(), false);
    private final Operator operator = new Operator(captured, new Actor("ada", null, null, USER), null);

    /** The captured principal is asked by identity; any other principal is the account as it stands now. */
    private void stub(boolean asCaptured, boolean live) {
        when(perm.canOnAll(
                        same(captured), eq(CLUSTER), eq(ResourceType.SUBSCRIPTION), eq("orders.*"), eq("message:read")))
                .thenReturn(asCaptured);
        when(perm.canOnAll(
                        argThat(p -> p != captured),
                        eq(CLUSTER),
                        eq(ResourceType.SUBSCRIPTION),
                        eq("orders.*"),
                        eq("message:read")))
                .thenReturn(live);
    }

    @Test
    void aTeamOnlyReaderStillHoldsThePermissionOnTheWholePattern() {
        stub(true, true);

        assertThat(handoff.stillHoldsOnAll(operator, CLUSTER, ResourceType.SUBSCRIPTION, "orders.*", "message:read"))
                .isTrue();
    }

    @Test
    void aGrantWithdrawnFromTheAccountIsSeenEvenThoughTheSessionStillCarriesIt() {
        stub(true, false);

        assertThat(handoff.stillHoldsOnAll(operator, CLUSTER, ResourceType.SUBSCRIPTION, "orders.*", "message:read"))
                .isFalse();
    }

    @Test
    void aClusterTheAccountCannotSeeAnyMoreIsNotSeen() {
        when(perm.canSeeCluster(any(), eq(CLUSTER))).thenReturn(true, false);

        assertThat(handoff.stillSees(operator, CLUSTER)).isFalse();
    }
}
