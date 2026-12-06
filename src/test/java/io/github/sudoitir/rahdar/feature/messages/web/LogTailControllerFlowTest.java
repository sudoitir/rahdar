package io.github.sudoitir.rahdar.feature.messages.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.LogTails;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.LogTailTicketView;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets.Target;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/** Following a log: what may be followed, a stream that is itself a subscription, and how the stream opens. */
class LogTailControllerFlowTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String BASE = "/clusters/" + CLUSTER + "/resources/";

    private final LogTails tails = mock(LogTails.class);
    private final ResourceTargets targets = mock(ResourceTargets.class);
    private final ClusterKinds kinds = mock(ClusterKinds.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final SseHub hub = mock(SseHub.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = standaloneSetup(new LogTailController(tails, targets, kinds, access, hub))
                .build();
    }

    private static String body(String partition) {
        return "{\"partition\":" + partition + ",\"filter\":\"key = 'a'\"}";
    }

    @Test
    void aResourceThatIsNotAPartitionedLogCannotBeFollowed() {
        when(kinds.partitioned(CLUSTER, "artemis.queue")).thenReturn(false);

        assertThatThrownBy(() -> mvc.perform(post(BASE + "artemis.queue/q/messages/tail")
                        .contentType("application/json")
                        .content(body("null"))))
                .hasRootCauseInstanceOf(IllegalArgumentException.class)
                .hasRootCauseMessage("Only a partitioned log can be followed.");
        verify(tails, never()).prepare(any(), any(), any(), any(), any());
    }

    @Test
    void aTopicIsFollowedAsADestinationWithThePartitionAndFilterTheCallerSent() throws Exception {
        ResourceId topic = ResourceId.of("kafka.topic", "orders");
        UUID ticket = UUID.randomUUID();
        when(kinds.partitioned(CLUSTER, "kafka.topic")).thenReturn(true);
        when(targets.require(CLUSTER, "kafka.topic", "orders", ResourceClass.DESTINATION, ResourceClass.SUBSCRIPTION))
                .thenReturn(new Target(topic, ResourceClass.DESTINATION));
        when(tails.prepare(CLUSTER, topic, ResourceClass.DESTINATION, 2, "key = 'a'"))
                .thenReturn(new LogTailTicketView(ticket, List.of(2), false));

        mvc.perform(post(BASE + "kafka.topic/orders/messages/tail")
                        .contentType("application/json")
                        .content(body("2")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticket").value(ticket.toString()))
                .andExpect(jsonPath("$.partitions[0]").value(2))
                .andExpect(jsonPath("$.endEstimated").value(false));
    }

    @Test
    void aStreamIsFollowedAsTheSubscriptionItIs() throws Exception {
        ResourceId stream = ResourceId.of("rabbitmq.stream", "events");
        when(kinds.partitioned(CLUSTER, "rabbitmq.stream")).thenReturn(true);
        when(targets.require(
                        CLUSTER, "rabbitmq.stream", "events", ResourceClass.DESTINATION, ResourceClass.SUBSCRIPTION))
                .thenReturn(new Target(stream, ResourceClass.SUBSCRIPTION));
        when(tails.prepare(CLUSTER, stream, ResourceClass.SUBSCRIPTION, null, "key = 'a'"))
                .thenReturn(new LogTailTicketView(UUID.randomUUID(), List.of(0), true));

        mvc.perform(post(BASE + "rabbitmq.stream/events/messages/tail")
                        .contentType("application/json")
                        .content(body("null")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.endEstimated").value(true));

        verify(tails).prepare(CLUSTER, stream, ResourceClass.SUBSCRIPTION, null, "key = 'a'");
    }

    @Test
    void aTicketThatIsGoneIsAGoneFrameAndTheStreamEnds() throws Exception {
        when(tails.open(eq(CLUSTER), any(), any())).thenReturn(Optional.empty());

        String frames = mvc.perform(get(BASE + "kafka.topic/orders/messages/tail/stream")
                        .param("ticket", UUID.randomUUID().toString()))
                .andExpect(request().asyncStarted())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(frames)
                .contains("event:error")
                .contains("log-tail-ticket-gone")
                .contains("410");
        verify(access).requireVisible(CLUSTER);
        verify(hub).register(eq(CLUSTER), any());
    }

    @Test
    void aTicketThatIsNotAUuidIsAskedForAsTheEmptyOneAndSoIsGone() throws Exception {
        when(tails.open(eq(CLUSTER), any(), any())).thenReturn(Optional.empty());

        mvc.perform(get(BASE + "kafka.topic/orders/messages/tail/stream").param("ticket", "not-a-uuid"))
                .andExpect(request().asyncStarted());
        mvc.perform(get(BASE + "kafka.topic/orders/messages/tail/stream"))
                .andExpect(request().asyncStarted());

        ArgumentCaptor<UUID> asked = ArgumentCaptor.forClass(UUID.class);
        verify(tails, times(2)).open(eq(CLUSTER), asked.capture(), any());
        assertThat(asked.getAllValues()).containsOnly(new UUID(0, 0));
    }

    @Test
    void anOpenedTailRunsUntilTheClientGoesAndSendsNoErrorFrame() throws Exception {
        LogTails.Running running = mock(LogTails.Running.class);
        UUID ticket = UUID.randomUUID();
        when(tails.open(eq(CLUSTER), eq(ticket), any())).thenReturn(Optional.of(running));

        String frames = mvc.perform(
                        get(BASE + "kafka.topic/orders/messages/tail/stream").param("ticket", ticket.toString()))
                .andExpect(request().asyncStarted())
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(frames).doesNotContain("event:error");
        verify(running, never()).stop();
    }
}
