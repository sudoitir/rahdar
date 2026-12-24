package io.github.sudoitir.rahdar.kernel.auditfeed.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHolds;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The shapes of the legal holds API: a page with how holds stand, a new hold, and a count. */
class LegalHoldControllerTest {

    private static final AuditHold RECORDS = new AuditHold(null, null, null, "alice", null, null, null);

    private final LegalHolds holds = mock(LegalHolds.class);
    private final MockMvc mvc =
            MockMvcBuilders.standaloneSetup(new LegalHoldController(holds)).build();

    private static LegalHold hold() {
        return new LegalHold(UUID.randomUUID(), "Case 7", RECORDS, null, null, "bob", Instant.EPOCH, null);
    }

    @Test
    void aListIsAPageWithItsCursorAndHowHoldsStand() throws Exception {
        LegalHold hold = hold();
        when(holds.list(eq(true), isNull(), eq(1)))
                .thenReturn(CursorPage.of(List.of(hold), 1, hold.id().toString()));
        when(holds.standing()).thenReturn(new LegalHolds.Standing(7, 1));

        mvc.perform(get("/legal-holds").param("active", "true").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pageSize").value(1))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.next").value(hold.id().toString()))
                .andExpect(jsonPath("$.data[0].active").value(true))
                .andExpect(jsonPath("$.data[0].placedBy").value("bob"))
                .andExpect(jsonPath("$.data[0].records.username").value("alice"))
                .andExpect(jsonPath("$.active").value(7))
                .andExpect(jsonPath("$.maxActive").value(200))
                .andExpect(jsonPath("$.instancesWithoutHolds").value(1));
    }

    @Test
    void aNewHoldSaysHowManyRecordsItCovers() throws Exception {
        LegalHold hold = hold();
        when(holds.place("Case 7", RECORDS)).thenReturn(hold);
        when(holds.covered(hold)).thenReturn(new HeldRecords.Count(12, false));

        mvc.perform(post("/legal-holds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Case 7\",\"records\":{\"username\":\"alice\"}}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.hold.reason").value("Case 7"))
                .andExpect(jsonPath("$.covers.rows").value(12));
    }

    @Test
    void aCountSaysWhenItStoppedEarly() throws Exception {
        when(holds.preview(any()))
                .thenReturn(new HeldRecords.ByMonth(
                        new HeldRecords.Count(1_000_000, true),
                        List.of(new HeldRecords.Month(YearMonth.of(2026, 3), 1_000_000))));

        mvc.perform(post("/legal-holds/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows").value(1_000_000))
                .andExpect(jsonPath("$.atLeast").value(true))
                .andExpect(jsonPath("$.months[0].month").value("2026-03"))
                .andExpect(jsonPath("$.months[0].rows").value(1_000_000));
    }
}
