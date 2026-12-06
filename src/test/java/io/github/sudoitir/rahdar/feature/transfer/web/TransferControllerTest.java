package io.github.sudoitir.rahdar.feature.transfer.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import io.github.sudoitir.rahdar.feature.transfer.TransferMode;
import io.github.sudoitir.rahdar.feature.transfer.TransferService;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogPurpose;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferPreviewRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferExecuteRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferPreviewRequest;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.web.servlet.MockMvc;

/** The transfer endpoints hand each body to the service that fits it and answer with the status the contract says. */
class TransferControllerTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID RUN = UUID.randomUUID();
    private static final String BASE = "/clusters/" + CLUSTER + "/transfers";

    private final TransferService transfers = mock(TransferService.class);
    private final HeavyRequests heavy = mock(HeavyRequests.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private MockMvc mvc;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(actors.resolve()).thenReturn(new Actor("alice", null, null, UUID.randomUUID(), null));
        when(heavy.run(any(), any(), any()))
                .thenAnswer(call -> ((Function<Object, Object>) call.getArgument(2)).apply(null));
        mvc = standaloneSetup(new TransferController(transfers, heavy, actors)).build();
    }

    @Test
    void aLogCopyBodyIsToldByItsFieldsAndPreviewedOnTheLogEngine() throws Exception {
        UUID target = UUID.randomUUID();

        mvc.perform(post(BASE + "/preview")
                        .contentType("application/json")
                        .content("{\"purpose\":\"COPY\",\"mode\":\"COPY\",\"source\":\"kafka.topic/orders\","
                                + "\"selection\":{\"ids\":[{\"partition\":0,\"offset\":1}]},\"targetClusterId\":\""
                                + target + "\",\"targetTopic\":\"kafka.topic/copy\",\"keepPartitions\":true}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<LogTransferPreviewRequest> sent = ArgumentCaptor.forClass(LogTransferPreviewRequest.class);
        verify(transfers).previewLog(eq(CLUSTER), sent.capture());
        assertThat(sent.getValue().purpose()).isEqualTo(LogPurpose.COPY);
        assertThat(sent.getValue().targetClusterId()).isEqualTo(target);
        verify(transfers, never()).preview(any(), any());
    }

    @Test
    void aQueueBodyIsPreviewedOnTheRelayEngine() throws Exception {
        mvc.perform(post(BASE + "/preview")
                        .contentType("application/json")
                        .content("{\"mode\":\"MOVE\",\"source\":\"artemis.queue/a\",\"sourceNodeId\":\""
                                + UUID.randomUUID() + "\",\"selection\":{\"kind\":\"ALL\"},\"targetClusterId\":\""
                                + UUID.randomUUID() + "\",\"targetNodeId\":\"" + UUID.randomUUID()
                                + "\",\"target\":\"artemis.queue/b\"}"))
                .andExpect(status().isCreated());

        ArgumentCaptor<TransferPreviewRequest> sent = ArgumentCaptor.forClass(TransferPreviewRequest.class);
        verify(transfers).preview(eq(CLUSTER), sent.capture());
        assertThat(sent.getValue().mode()).isEqualTo(TransferMode.MOVE);
        verify(transfers, never()).previewLog(any(), any());
    }

    @Test
    void executeStopResumeAndReturnAreAcceptedAndHandedToTheService() throws Exception {
        mvc.perform(post(BASE + "/runs/{r}/execute", RUN)
                        .contentType("application/json")
                        .content("{\"planHash\":\"h\",\"override\":false,\"acknowledged\":[\"w\"]}"))
                .andExpect(status().isAccepted());
        mvc.perform(post(BASE + "/runs/{r}/stop", RUN)).andExpect(status().isOk());
        mvc.perform(post(BASE + "/runs/{r}/resume", RUN)).andExpect(status().isAccepted());
        mvc.perform(post(BASE + "/runs/{r}/return", RUN)).andExpect(status().isAccepted());

        verify(transfers).executeRun(CLUSTER, RUN, new TransferExecuteRequest("h", false, List.of("w"), null));
        verify(transfers).stopRun(CLUSTER, RUN);
        verify(transfers).resumeRun(CLUSTER, RUN);
        verify(transfers).returnRun(CLUSTER, RUN);
    }

    @Test
    void theHistoryAndOrphansArePagedAndARunIsReadById() throws Exception {
        when(transfers.historyRuns(CLUSTER)).thenReturn(List.of());
        when(transfers.orphans(CLUSTER)).thenReturn(List.of());

        mvc.perform(get(BASE + "/runs").param("page", "1").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get(BASE + "/orphans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));
        mvc.perform(get(BASE + "/runs/{r}", RUN)).andExpect(status().isOk());

        verify(transfers).getRun(CLUSTER, RUN);
    }
}
