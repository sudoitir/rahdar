package io.github.sudoitir.rahdar.platform.clusters.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ClusterFeatureInterceptorTest {

    private static final UUID CLUSTER = UUID.fromString("0192e5a0-0000-7000-8000-000000000001");

    private final ClusterFeatureService features = mock(ClusterFeatureService.class);
    private final ClusterFeatureInterceptor interceptor = new ClusterFeatureInterceptor(features);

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

        verify(features).require(CLUSTER, "subscriptions.manage");
        verify(features).require(CLUSTER, "connections.close");
        verify(features).require(CLUSTER, "routing.manage");
        verify(features).require(CLUSTER, "artemis.configuration.apply");
        verify(features).require(CLUSTER, "kafka.schemas.manage");
    }

    @Test
    void aPreviewIsRefusedWithTheWriteItPreviews() {
        call("POST", "/resources/artemis.queue/orders/messages/produce/preview");

        verify(features).require(CLUSTER, "messages.send");
    }

    @Test
    void aReadIsNeverCheckedHere() {
        call("GET", "/subscriptions");
        call("GET", "/artemis/diverts");
        call("GET", "/kafka/schemas/orders-value");

        verify(features, never()).require(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void aPathTheTableDoesNotKnowPasses() {
        call("POST", "/resources/artemis.queue/orders/messages:move");
        call("POST", "/alerts/rules");

        verify(features, never()).require(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void anUnavailableFeatureRefusesTheRequestWithItsReason() {
        doThrow(new ConflictException("feature-unavailable", "Change subscriptions is not available on this cluster."))
                .when(features)
                .require(CLUSTER, "subscriptions.manage");

        assertThatThrownBy(() -> call("POST", "/subscriptions"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("not available on this cluster");
    }

    @Test
    void aFeatureTheSystemCannotHaveAnswersNotFound() {
        doThrow(new NotFoundException("Transfers", CLUSTER)).when(features).require(CLUSTER, "transfers");

        assertThatThrownBy(() -> call("POST", "/transfers/preview")).isInstanceOf(NotFoundException.class);
    }

    @Test
    void theRouteTableNamesOneFeatureForOnePath() {
        assertThat(ClusterFeatureRoutes.featureOf("POST", "/api/v1/clusters/" + CLUSTER + "/sql/query"))
                .contains("sql");
        assertThat(ClusterFeatureRoutes.featureOf("GET", "/api/v1/clusters/" + CLUSTER + "/sql/history"))
                .isEmpty();
    }
}
