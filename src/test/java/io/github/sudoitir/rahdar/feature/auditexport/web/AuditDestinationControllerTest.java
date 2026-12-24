package io.github.sudoitir.rahdar.feature.auditexport.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.sudoitir.rahdar.feature.auditexport.AuditDestination;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinationKind;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinationSettings;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.Request;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.Resend;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.Status;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.TestResult;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.Delivery;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The shapes of the audit destinations API. */
class AuditDestinationControllerTest {

    private static final UUID ID = UUID.randomUUID();

    private final AuditDestinations destinations = mock(AuditDestinations.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AuditDestinationController(destinations))
            .build();

    private static Status syslog(int failures, Long refused) {
        AuditDestination destination = new AuditDestination(
                ID,
                "siem",
                AuditDestinationKind.SYSLOG,
                true,
                new AuditDestinationSettings("siem.example", 6514, null, null, null, null, null, null, null, null),
                List.of(),
                null,
                7,
                null,
                Instant.EPOCH,
                Instant.EPOCH);
        return new Status(
                destination,
                10,
                Optional.of(new Delivery(failures, "REFUSED entry 8: no", Instant.EPOCH, null, Instant.EPOCH)),
                Instant.EPOCH,
                Instant.EPOCH.plusSeconds(60),
                refused);
    }

    @Test
    void aDestinationSaysHowFarItIsAndWhetherItConfirms() throws Exception {
        when(destinations.get(ID)).thenReturn(syslog(3, 8L));

        mvc.perform(get("/audit-destinations/" + ID))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.settings.host").value("siem.example"))
                .andExpect(jsonPath("$.secretsSet").isEmpty())
                .andExpect(jsonPath("$.hasPath").value(false))
                .andExpect(jsonPath("$.delivery.confirmed").value(false))
                .andExpect(jsonPath("$.delivery.deliveredEntry").value(7))
                .andExpect(jsonPath("$.delivery.waitingEntries").value(3))
                .andExpect(jsonPath("$.delivery.keptUntil").value("1970-01-01T00:01:00Z"))
                .andExpect(jsonPath("$.delivery.failures").value(3))
                .andExpect(jsonPath("$.delivery.nextAttemptAt").exists())
                .andExpect(jsonPath("$.delivery.refusedEntry").value(8));
    }

    @Test
    void allAreListedAPageAtATime() throws Exception {
        when(destinations.list()).thenReturn(List.of(syslog(0, null), syslog(3, 8L)));

        mvc.perform(get("/audit-destinations").param("size", "1").param("page", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].delivery.refusedEntry").value(8))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void oneIsAddedWithItsSecretsWhichAreNotReturned() throws Exception {
        when(destinations.create(any())).thenReturn(syslog(0, null));

        String answer = mvc.perform(post("/audit-destinations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"hook","kind":"WEBHOOK","enabled":true,
                                 "settings":{"url":"https://siem.example/"},"secrets":{"signingKey":"the-key"}}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.delivery.nextAttemptAt").isEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        ArgumentCaptor<Request> request = ArgumentCaptor.forClass(Request.class);
        verify(destinations).create(request.capture());
        assertThat(request.getValue().secrets()).isEqualTo(Map.of("signingKey", "the-key"));
        assertThat(answer).doesNotContain("the-key");
    }

    @Test
    void theEntryToLeaveOutHasToBeNamed() throws Exception {
        when(destinations.skip(ID, 8)).thenReturn(syslog(0, null));

        mvc.perform(post("/audit-destinations/" + ID + "/skip")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/audit-destinations/" + ID + "/skip")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"entry\":8}"))
                .andExpect(status().isOk());
    }

    @Test
    void sendingAgainIsPreviewedAndNeedsATime() throws Exception {
        Instant from = Instant.parse("2026-12-01T00:00:00Z");
        when(destinations.previewResend(ID, from)).thenReturn(new Resend(5, from.plusSeconds(1), 3, false));
        when(destinations.resend(ID, from)).thenReturn(syslog(0, null));

        mvc.perform(get("/audit-destinations/" + ID + "/resend").param("from", from.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstEntry").value(5))
                .andExpect(jsonPath("$.entries").value(3))
                .andExpect(jsonPath("$.complete").value(false));
        mvc.perform(post("/audit-destinations/" + ID + "/resend")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/audit-destinations/" + ID + "/resend")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"from\":\"" + from + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void aTestSaysWhatWentWrong() throws Exception {
        when(destinations.test(ID)).thenReturn(new TestResult(false, "CERTIFICATE", "Not trusted."));

        mvc.perform(post("/audit-destinations/" + ID + "/test"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sent").value(false))
                .andExpect(jsonPath("$.reason").value("CERTIFICATE"));
    }
}
