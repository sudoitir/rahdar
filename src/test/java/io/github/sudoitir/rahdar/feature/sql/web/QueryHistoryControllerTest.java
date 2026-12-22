package io.github.sudoitir.rahdar.feature.sql.web;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup;

import io.github.sudoitir.rahdar.feature.sql.QueryHistory;
import io.github.sudoitir.rahdar.feature.sql.QueryHistory.Item;
import io.github.sudoitir.rahdar.feature.sql.QueryHistory.Outcome;
import io.github.sudoitir.rahdar.kernel.core.Cursor;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;

/** The caller's own search history over HTTP: paging, deleting one entry or all, and the refusals. */
class QueryHistoryControllerTest {

    private static final UUID ME = UUID.randomUUID();
    private static final UUID ENTRY = UUID.randomUUID();
    private static final Cursor OLDER = Cursor.of(Instant.parse("2026-12-20T10:00:00Z"), 0);

    private final QueryHistory history = mock(QueryHistory.class);
    private final ActorResolver actors = mock(ActorResolver.class);
    private final QueryHistoryController controller = new QueryHistoryController(history, actors);
    private final MockMvc mvc = standaloneSetup(controller).build();

    private void signedInAs(UUID userId) {
        when(actors.resolve()).thenReturn(new Actor("me", null, null, userId));
    }

    @Test
    void theListIsTheCallersOwnPageWithItsCursorAndEachOutcomeNamed() throws Exception {
        signedInAs(ME);
        when(history.list(ME, OLDER, 2))
                .thenReturn(CursorPage.of(
                        List.of(
                                new Item(
                                        ENTRY,
                                        Instant.parse("2026-12-19T10:00:00Z"),
                                        "SELECT 1",
                                        3,
                                        42,
                                        Outcome.PARTIAL,
                                        120L),
                                new Item(
                                        UUID.randomUUID(),
                                        Instant.parse("2026-12-19T09:00:00Z"),
                                        "SELECT 2",
                                        0,
                                        0,
                                        Outcome.REFUSED,
                                        null)),
                        2,
                        "older"));

        mvc.perform(get("/sql/history").param("cursor", OLDER.encode()).param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].ranAt").value("2026-12-19T10:00:00Z"))
                .andExpect(jsonPath("$.data[0].query").value("SELECT 1"))
                .andExpect(jsonPath("$.data[0].clusters").value(3))
                .andExpect(jsonPath("$.data[0].rows").value(42))
                .andExpect(jsonPath("$.data[0].outcome").value("PARTIAL"))
                .andExpect(jsonPath("$.data[0].durationMs").value(120))
                .andExpect(jsonPath("$.data[1].outcome").value("REFUSED"))
                .andExpect(jsonPath("$.pageSize").value(2))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.next").value("older"));
    }

    @Test
    void withoutParametersTheFirstPageOfFiftyIsAsked() throws Exception {
        signedInAs(ME);
        when(history.list(ME, null, 50)).thenReturn(CursorPage.of(List.of(), 50, null));

        mvc.perform(get("/sql/history"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0))
                .andExpect(jsonPath("$.next").doesNotExist());
    }

    @Test
    void aSizeOutOfRangeIsRefusedAndNotClamped() {
        signedInAs(ME);

        assertThatThrownBy(() -> controller.list(null, 501))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("size must be between 1 and 500.");
        assertThatThrownBy(() -> controller.list(null, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deletingOneEntryAnswers204() throws Exception {
        signedInAs(ME);
        when(history.delete(ME, ENTRY)).thenReturn(true);

        mvc.perform(delete("/sql/history/" + ENTRY)).andExpect(status().isNoContent());
    }

    @Test
    void anEntryThatIsNotTheCallersIsReportedAsNotFound() {
        signedInAs(ME);
        when(history.delete(ME, ENTRY)).thenReturn(false);

        assertThatThrownBy(() -> controller.delete(ENTRY)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void clearingTheHistoryRemovesOnlyTheCallersEntries() throws Exception {
        signedInAs(ME);

        mvc.perform(delete("/sql/history")).andExpect(status().isNoContent());

        verify(history).deleteAll(ME);
    }

    @Test
    void aTokenOrSystemActorHasNoHistoryToReadOrClear() {
        signedInAs(null);

        assertThatThrownBy(() -> controller.list(null, 50)).isInstanceOf(ResourceForbiddenException.class);
        assertThatThrownBy(controller::deleteAll).isInstanceOf(ResourceForbiddenException.class);
        verify(history, never()).deleteAll(org.mockito.ArgumentMatchers.any());
    }
}
