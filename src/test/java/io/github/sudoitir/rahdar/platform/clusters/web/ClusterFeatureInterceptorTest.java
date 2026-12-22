package io.github.sudoitir.rahdar.platform.clusters.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClustersProblems;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ClusterFeatureInterceptorTest {

    private static final UUID CLUSTER = UUID.fromString("0192e5a0-0000-7000-8000-000000000001");

    private final ClusterFeatureService features = mock(ClusterFeatureService.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ClusterFeatureInterceptor interceptor =
            new ClusterFeatureInterceptor(new ClusterFeatureGuard(features, access, mock(BrokerSystems.class)));

    private void call(String method, String path) {
        interceptor.preHandle(
                new MockHttpServletRequest(method, "/api/v1/clusters/" + CLUSTER + path),
                new MockHttpServletResponse(),
                new Object());
    }

    @Test
    void aWriteIsCheckedAgainstTheFeatureItActsThrough() {
        call("POST", "/subscriptions");
        call("POST", "/resources/artemis.queue/orders:close");
        call("DELETE", "/artemis/diverts/audit");
        call("POST", "/artemis/config/apply");
        call("PUT", "/kafka/schemas/bindings");

        verify(features).require(CLUSTER, "subscriptions.manage", false);
        verify(features).require(CLUSTER, "connections.close", false);
        verify(features).require(CLUSTER, "routing.manage", false);
        verify(features).require(CLUSTER, "artemis.configuration.apply", false);
        verify(features).require(CLUSTER, "kafka.schemas.manage", false);
    }

    @Test
    void aCallerWhoMayReadTheClusterIsGivenTheReason() {
        when(access.holds(CLUSTER, "cluster:read")).thenReturn(true);

        call("POST", "/subscriptions");

        verify(features).require(CLUSTER, "subscriptions.manage", true);
    }

    @Test
    void aClusterTheCallerMayNotSeeIsNotFoundBeforeAnythingIsSaidAboutIt() {
        doThrow(new NotFoundException("Cluster", CLUSTER)).when(access).requireVisible(CLUSTER);

        assertThatThrownBy(() -> call("POST", "/subscriptions")).isInstanceOf(NotFoundException.class);
        verify(features, never()).require(any(), any(), anyBoolean());
    }

    @Test
    void aPreviewIsRefusedWithTheWriteItPreviews() {
        call("POST", "/resources/artemis.queue/orders/messages/produce/preview");

        verify(features).require(CLUSTER, "messages.send", false);
    }

    @Test
    void aReadIsNeverCheckedHere() {
        call("GET", "/subscriptions");
        call("GET", "/artemis/diverts");
        call("GET", "/kafka/schemas/orders-value");

        verify(features, never()).require(any(), any(), anyBoolean());
    }

    @Test
    void aMessageActionIsCheckedAgainstTheFeatureOfItsAction() {
        call("POST", "/resources/artemis.queue/orders/messages:move");
        call("POST", "/resources/artemis.queue/orders/messages:retry");
        call("POST", "/resources/artemis.queue/orders/messages:delete");
        call("POST", "/resources/artemis.queue/orders/messages:expire");

        verify(features, org.mockito.Mockito.times(2)).require(CLUSTER, "messages.move", false);
        verify(features, org.mockito.Mockito.times(2)).require(CLUSTER, "messages.delete", false);
    }

    @Test
    void aPathTheTableDoesNotKnowPasses() {
        call("POST", "/alerts/rules");

        verify(features, never()).require(any(), any(), anyBoolean());
    }

    @Test
    void anUnavailableFeatureRefusesTheRequestWithItsReason() {
        doThrow(new ConflictException(
                        ClustersProblems.FEATURE_UNAVAILABLE, "Change subscriptions is not available on this cluster."))
                .when(features)
                .require(CLUSTER, "subscriptions.manage", false);

        assertThatThrownBy(() -> call("POST", "/subscriptions"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("not available on this cluster");
    }

    @Test
    void aFeatureTheSystemCannotHaveAnswersNotFound() {
        doThrow(new NotFoundException("Transfers", CLUSTER)).when(features).require(CLUSTER, "transfers", false);

        assertThatThrownBy(() -> call("POST", "/transfers/preview")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theRouteTableNamesOneFeatureForOnePath() {
        assertThat(ClusterFeatureRoutes.featureOf("POST", "/api/v1/clusters/" + CLUSTER + "/sql/index/subscriptions"))
                .contains("sql.index");
        assertThat(ClusterFeatureRoutes.featureOf("GET", "/api/v1/clusters/" + CLUSTER + "/sql/history"))
                .isEmpty();
    }
}
