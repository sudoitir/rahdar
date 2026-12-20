package io.github.sudoitir.rahdar.feature.sql.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import io.github.sudoitir.rahdar.feature.sql.SavedQueryService;
import io.github.sudoitir.rahdar.feature.sql.SavedQueryService.Draft;
import io.github.sudoitir.rahdar.feature.sql.SavedQueryService.Saved;
import io.github.sudoitir.rahdar.feature.sql.internal.persistence.SavedQuery.Visibility;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

/** Saved searches over HTTP: what each verb hands the service and how a saved search is shown back. */
class SavedQueryControllerTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();
    private static final Instant AT = Instant.parse("2026-12-19T12:00:00Z");

    private final SavedQueryService service = mock(SavedQueryService.class);
    private final MockMvc mvc =
            standaloneSetup(new SavedQueryController(service)).build();

    private static Saved saved(String name, Visibility visibility, boolean mine, int hidden) {
        return new Saved(ID, name, "SELECT * FROM 'a.*'", visibility, OWNER, "ana", mine, AT, hidden);
    }

    @Test
    void theListIsOnePageHoldingEverySavedSearchWithItsOwnerAndHiddenClusters() throws Exception {
        when(service.list())
                .thenReturn(List.of(
                        saved("mine", Visibility.PRIVATE, true, 0), saved("team", Visibility.SHARED, false, 2)));

        mvc.perform(get("/sql/saved"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].name").value("mine"))
                .andExpect(jsonPath("$.data[0].visibility").value("PRIVATE"))
                .andExpect(jsonPath("$.data[0].mine").value(true))
                .andExpect(jsonPath("$.data[1].owner.name").value("ana"))
                .andExpect(jsonPath("$.data[1].hiddenClusters").value(2))
                .andExpect(jsonPath("$.data[1].updatedAt").value("2026-12-19T12:00:00Z"))
                .andExpect(jsonPath("$.count").value(2));
    }

    @Test
    void anEmptyListIsStillAPageOfSizeOne() throws Exception {
        when(service.list()).thenReturn(List.of());

        mvc.perform(get("/sql/saved"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0))
                .andExpect(jsonPath("$.count").value(0))
                .andExpect(jsonPath("$.pageSize").value(1))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void creatingAnswers201AndPassesTheRequestAsTheDraft() throws Exception {
        when(service.create(any(Draft.class))).thenReturn(saved("new", Visibility.SHARED, true, 0));

        mvc.perform(post("/sql/saved")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"new\",\"query\":\"SELECT 1\",\"visibility\":\"SHARED\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("new"))
                .andExpect(jsonPath("$.visibility").value("SHARED"));

        ArgumentCaptor<Draft> draft = ArgumentCaptor.forClass(Draft.class);
        verify(service).create(draft.capture());
        assertThat(draft.getValue()).isEqualTo(new Draft("new", "SELECT 1", "SHARED"));
    }

    @Test
    void updatingNamesTheSavedSearchInThePath() throws Exception {
        when(service.update(eq(ID), any(Draft.class))).thenReturn(saved("renamed", Visibility.PRIVATE, true, 0));

        mvc.perform(put("/sql/saved/" + ID)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"renamed\",\"query\":\"SELECT 2\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("renamed"));

        verify(service).update(ID, new Draft("renamed", "SELECT 2", null));
    }

    @Test
    void deletingAnswers204AndAsksTheServiceToRemoveIt() throws Exception {
        mvc.perform(delete("/sql/saved/" + ID)).andExpect(status().isNoContent());

        verify(service).delete(ID);
    }

    @Test
    void aRefusalFromTheServiceIsNotSwallowed() {
        org.mockito.Mockito.doThrow(new NotFoundException("saved search", ID))
                .when(service)
                .delete(ID);

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> mvc.perform(delete("/sql/saved/" + ID)))
                .hasRootCauseInstanceOf(NotFoundException.class);
    }
}
