package io.github.sudoitir.rahdar.kernel.lifecycle.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.lifecycle.AuditHoldRelease;
import io.github.sudoitir.rahdar.kernel.lifecycle.AuditHoldRelease.Preview;
import io.github.sudoitir.rahdar.kernel.lifecycle.AuditHoldRelease.Retention;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeStatus;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The shapes of what a release deletes, and of the retention behind it. */
class AuditHoldReleaseControllerTest {

    private static final Instant CUTOFF = Instant.parse("2026-09-19T00:00:00Z");

    private final AuditHoldRelease release = mock(AuditHoldRelease.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AuditHoldReleaseController(release))
            .build();

    @Test
    void theRetentionSaysWhenItDeletesAndHowTheLastPurgeEnded() throws Exception {
        when(release.retention())
                .thenReturn(new Retention("90d", CUTOFF, null, new PurgeStatus.Last(CUTOFF, 0, "It stopped.")));

        mvc.perform(get("/legal-holds/retention"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.retention").value("90d"))
                .andExpect(jsonPath("$.cutoff").exists())
                .andExpect(jsonPath("$.nextPurgeAt").isEmpty())
                .andExpect(jsonPath("$.lastPurgeError").value("It stopped."));
    }

    @Test
    void aReleaseSaysByMonthWhatGoesAndWhatStays() throws Exception {
        UUID id = UUID.randomUUID();
        HeldRecords.Release found =
                new HeldRecords.Release(List.of(new HeldRecords.Freed(YearMonth.of(2026, 3), 4, 3, 2, 1)), true);
        when(release.preview(id)).thenReturn(new Preview(new Retention("90d", CUTOFF, null, null), found, null));

        mvc.perform(get("/legal-holds/{id}/release-preview", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.months[0].month").value("2026-03"))
                .andExpect(jsonPath("$.months[0].due").value(4))
                .andExpect(jsonPath("$.months[0].undelivered").value(3))
                .andExpect(jsonPath("$.months[0].later").value(2))
                .andExpect(jsonPath("$.months[0].kept").value(1))
                .andExpect(jsonPath("$.atLeast").value(true))
                .andExpect(jsonPath("$.purgeRefused").isEmpty());
    }

    @Test
    void aRefusedPurgeIsSaidInsteadOfACount() throws Exception {
        UUID id = UUID.randomUUID();
        when(release.preview(id))
                .thenReturn(new Preview(new Retention("90d", CUTOFF, null, null), null, "A plugin does not answer."));

        mvc.perform(get("/legal-holds/{id}/release-preview", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.months").isEmpty())
                .andExpect(jsonPath("$.atLeast").value(false))
                .andExpect(jsonPath("$.purgeRefused").value("A plugin does not answer."));
    }
}
