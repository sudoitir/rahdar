package io.github.sudoitir.rahdar.feature.messages.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterExclusions;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings;
import io.github.sudoitir.rahdar.feature.messages.DlqService;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMapping;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMappingRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterWatermark;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/** The dead-letter mapping endpoints: list, map by hand and unmap, each handed to the mappings. */
class DeadLetterMappingEndpointsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String BASE = "/clusters/" + CLUSTER + "/dead-letters/mappings";

    private final DeadLetterMappings mappings = mock(DeadLetterMappings.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = standaloneSetup(new DeadLetterController(
                        mock(DlqService.class),
                        mappings,
                        mock(DeadLetterConventions.class),
                        mock(DeadLetterExclusions.class)))
                .build();
    }

    private static DeadLetterMapping mapping(UUID id) {
        return new DeadLetterMapping(
                id,
                "kafka.topic/orders.dlt",
                List.of("kafka.topic/orders"),
                List.of(new DeadLetterWatermark(0, 12)),
                "alice",
                Instant.parse("2026-12-01T00:00:00Z"));
    }

    @Test
    void theMappingsAreListedWithTheirWatermarks() throws Exception {
        when(mappings.list(CLUSTER)).thenReturn(List.of(mapping(UUID.randomUUID())));

        mvc.perform(get(BASE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].deadLetter").value("kafka.topic/orders.dlt"))
                .andExpect(jsonPath("$.data[0].redrivenThrough[0].offset").value(12));
    }

    @Test
    void theMappingsAreReadPageByPage() throws Exception {
        when(mappings.list(CLUSTER))
                .thenReturn(
                        List.of(mapping(UUID.randomUUID()), mapping(UUID.randomUUID()), mapping(UUID.randomUUID())));

        mvc.perform(get(BASE).param("page", "2").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(2))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.count").value(3))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void anOperatorMapsATopicByHandAndTheMappingComesBack() throws Exception {
        when(mappings.put(any(), any())).thenReturn(mapping(UUID.randomUUID()));

        mvc.perform(put(BASE)
                        .contentType("application/json")
                        .content("{\"deadLetter\":\"kafka.topic/orders.dlt\",\"origins\":[\"kafka.topic/orders\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.origins[0]").value("kafka.topic/orders"));

        verify(mappings)
                .put(CLUSTER, new DeadLetterMappingRequest("kafka.topic/orders.dlt", List.of("kafka.topic/orders")));
    }

    @Test
    void aMappingWithNoOriginsOrNoOriginsFieldReachesTheMappings() throws Exception {
        when(mappings.put(any(), any())).thenReturn(mapping(UUID.randomUUID()));

        mvc.perform(put(BASE).contentType("application/json").content("{\"deadLetter\":\"x\",\"origins\":[]}"))
                .andExpect(status().isOk());
        mvc.perform(put(BASE).contentType("application/json").content("{\"deadLetter\":\"x\"}"))
                .andExpect(status().isOk());

        verify(mappings).put(CLUSTER, new DeadLetterMappingRequest("x", List.of()));
        verify(mappings).put(CLUSTER, new DeadLetterMappingRequest("x", null));
    }

    @Test
    void aMappingWithoutADeadLetterTopicIsRejectedBeforeItReachesTheMappings() throws Exception {
        mvc.perform(put(BASE).contentType("application/json").content("{\"origins\":[]}"))
                .andExpect(status().isBadRequest());

        verify(mappings, never()).put(any(), any());
    }

    @Test
    void unmappingAnswersNoContentAndAsksForThatMappingOnly() throws Exception {
        UUID id = UUID.randomUUID();

        mvc.perform(delete(BASE + "/{m}", id)).andExpect(status().isNoContent());

        verify(mappings).delete(CLUSTER, id);
    }
}
