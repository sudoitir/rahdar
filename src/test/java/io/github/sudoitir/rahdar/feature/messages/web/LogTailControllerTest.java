package io.github.sudoitir.rahdar.feature.messages.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import io.github.sudoitir.rahdar.feature.messages.FilterMaskedFieldException;
import io.github.sudoitir.rahdar.feature.messages.FilterSyntaxException;
import io.github.sudoitir.rahdar.feature.messages.LogTails;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.stream.SseHub;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;

/** What the tail stream says when opening it is refused: the same problems as the REST path, as an error frame. */
class LogTailControllerTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String PATH = "/clusters/" + CLUSTER + "/resources/kafka.topic/orders/messages/tail/stream";

    private final LogTails tails = mock(LogTails.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = standaloneSetup(new LogTailController(
                        tails,
                        mock(ResourceTargets.class),
                        mock(ClusterKinds.class),
                        mock(ClusterAccessGuard.class),
                        mock(SseHub.class)))
                .build();
    }

    private String frameFor(RuntimeException refusal) throws Exception {
        when(tails.open(eq(CLUSTER), any(), any())).thenThrow(refusal);
        return mvc.perform(get(PATH).param("ticket", UUID.randomUUID().toString()))
                .andExpect(request().asyncStarted())
                .andReturn()
                .getResponse()
                .getContentAsString();
    }

    @Test
    void aFilterNotInTheDialectIsAnInvalidFilterFrame() throws Exception {
        String body =
                frameFor(new FilterSyntaxException("The filter is not valid at position 3: unexpected AND.", "AND"));

        org.assertj.core.api.Assertions.assertThat(body)
                .contains("event:error")
                .contains("invalid-filter")
                .contains("400")
                .contains("unexpected AND");
    }

    @Test
    void aMaskedFieldIsAFilterMaskedFieldFrameNamingTheField() throws Exception {
        String body = frameFor(new FilterMaskedFieldException("key"));

        org.assertj.core.api.Assertions.assertThat(body)
                .contains("filter-masked-field")
                .contains("403")
                .contains("\"field\":\"key\"");
    }

    @Test
    void aRefusedCallerIs403() throws Exception {
        String body = frameFor(new AccessDeniedException("no"));

        org.assertj.core.api.Assertions.assertThat(body)
                .contains("access-denied")
                .contains("403");
    }

    @Test
    void aTopicTheCallerCannotSeeIs404() throws Exception {
        String body = frameFor(new NotFoundException("destination", "orders"));

        org.assertj.core.api.Assertions.assertThat(body).contains("not-found").contains("404");
    }

    @Test
    void anythingElseIsALogTailFailedProblemWithTheMessageRedacted() throws Exception {
        String body = frameFor(new IllegalStateException("broker said password=hunter2 is wrong"));

        org.assertj.core.api.Assertions.assertThat(body)
                .contains("log-tail-failed")
                .doesNotContain("invalid-filter")
                .doesNotContain("hunter2")
                .contains("Rahdar could not read the topic");
    }
}
