package io.github.sudoitir.rahdar.kernel.stream.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.kernel.stream.StreamTopicRegistry;
import io.github.sudoitir.rahdar.kernel.stream.Subscriber;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/** {@code GET /api/v1/estate/stream}: which topics it carries, who may open it, and what it sends on connect. */
class EstateStreamControllerTest {

    private final SseHub hub = mock(SseHub.class);
    private final StreamTopicRegistry topics = mock(StreamTopicRegistry.class);
    private final ReplicaRegistry replica = mock(ReplicaRegistry.class);
    private final EstateStreamController controller = new EstateStreamController(hub, topics, replica);

    @BeforeEach
    void signIn() {
        when(topics.pluginTopics()).thenReturn(Set.of("notes", "audit"));
        RahdarPrincipal principal = new RahdarPrincipal(UUID.randomUUID(), "viewer", Set.of(), false);
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, List.of()));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private void open(String topicList, Long param, Long header) {
        controller.stream(topicList, param, header, new MockHttpServletRequest(), new MockHttpServletResponse());
    }

    @Test
    void aBuiltInTopicAloneIsRefusedWithTheDeclaredProblemType() {
        assertThatThrownBy(() -> open("topology", null, null))
                .isInstanceOfSatisfying(ErrorResponseException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(e.getBody().getType()).isEqualTo(StreamProblems.STREAM_TOPICS_UNKNOWN.uri());
                    assertThat(e.getBody().getDetail()).contains("topology");
                });

        verifyNoInteractions(hub);
    }

    @Test
    void aMixedListKeepsOnlyThePluginTopics() {
        open("topology, notes ,health", null, null);

        ArgumentCaptor<Subscriber> captor = ArgumentCaptor.forClass(Subscriber.class);
        verify(hub).registerEstate(captor.capture());
        assertThat(captor.getValue().topics()).containsExactly("notes");
        verify(hub).greet(captor.getValue());
    }

    @Test
    void aReconnectWithALastEventIdIsToldToResyncAndNothingIsReplayed() {
        open("notes", 12L, null);
        open("notes", null, 7L);

        verify(hub, times(2)).sendTo(any(Subscriber.class), eq(SseHub.RESYNC), any());
    }

    @Test
    void aFirstConnectionIsNotToldToResync() {
        open("notes", null, null);

        verify(hub, never()).sendTo(any(Subscriber.class), eq(SseHub.RESYNC), any());
    }

    @Test
    void aReplicaThatIsDrainingRefusesANewStream() {
        for (ReplicaRegistry.State state : List.of(ReplicaRegistry.State.DRAINING, ReplicaRegistry.State.STOPPED)) {
            when(replica.state()).thenReturn(state);

            assertThatThrownBy(() -> open("notes", null, null))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        }
        verifyNoInteractions(hub);
    }

    @Test
    void aCallerWhoIsSignedOutGets401() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> open("notes", null, null))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));

        verifyNoInteractions(hub);
    }
}
