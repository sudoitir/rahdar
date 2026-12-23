package io.github.sudoitir.rahdar.feature.auditexport.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.sudoitir.rahdar.feature.auditexport.AuditChain;
import io.github.sudoitir.rahdar.feature.auditexport.AuditChain.Overview;
import io.github.sudoitir.rahdar.feature.auditexport.AuditChainEntryKind;
import io.github.sudoitir.rahdar.feature.auditexport.AuditChainFindingCode;
import io.github.sudoitir.rahdar.feature.auditexport.AuditChainVerifications;
import io.github.sudoitir.rahdar.feature.auditexport.AuditVerificationStatus;
import io.github.sudoitir.rahdar.feature.auditexport.ChainEntry;
import io.github.sudoitir.rahdar.feature.auditexport.ChainHead;
import io.github.sudoitir.rahdar.feature.auditexport.ChainState;
import io.github.sudoitir.rahdar.feature.auditexport.Verification;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Finding;
import io.github.sudoitir.rahdar.feature.auditexport.VerificationProgress.Stage;
import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFollowers.Standing;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** The shapes of the audit chain API. */
class AuditChainControllerTest {

    private static final String HASH = "a".repeat(64);

    private final AuditChain chain = mock(AuditChain.class);
    private final AuditChainVerifications verifications = mock(AuditChainVerifications.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AuditChainController(chain, verifications))
            .build();

    private static Verification verification(VerificationProgress progress, AuditVerificationStatus status) {
        return new Verification(UUID.randomUUID(), status, "alice", Instant.EPOCH, null, List.of(), progress, 1L, 0);
    }

    @Test
    void theChainSaysHowItStandsAndWhatWaits() throws Exception {
        ChainState state = new ChainState(
                true, Instant.EPOCH, "alice", 12, HASH, Instant.EPOCH, 3, HASH, AuditPosition.START, Instant.EPOCH);
        when(chain.overview()).thenReturn(new Overview(state, Optional.of(new Standing(2, Instant.EPOCH))));

        mvc.perform(get("/audit-chain"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(true))
                .andExpect(jsonPath("$.headEntry").value(12))
                .andExpect(jsonPath("$.headHash").value(HASH))
                .andExpect(jsonPath("$.firstEntry").value(3))
                .andExpect(jsonPath("$.waitingSince").exists())
                .andExpect(jsonPath("$.failures").value(2));
    }

    @Test
    void anEntryIsListedWithoutItsContent() throws Exception {
        ChainEntry entry = new ChainEntry(
                7,
                AuditChainEntryKind.EVENT,
                new AuditPosition(1, 1),
                41L,
                Instant.EPOCH,
                HASH,
                HASH,
                "{\"username\":\"alice\"}");
        when(chain.entries(9L, 1)).thenReturn(CursorPage.of(List.of(entry), 1, "7"));

        mvc.perform(get("/audit-chain/entries").param("cursor", "9").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next").value("7"))
                .andExpect(jsonPath("$.data[0].entry").value(7))
                .andExpect(jsonPath("$.data[0].kind").value("EVENT"))
                .andExpect(jsonPath("$.data[0].auditEventId").value(41))
                .andExpect(jsonPath("$.data[0].body").doesNotExist())
                .andExpect(jsonPath("$.data[0].length()").value(6));
    }

    @Test
    void aVerificationSaysWhatItCheckedAndWhatNot() throws Exception {
        VerificationProgress progress = VerificationProgress.builder()
                .stage(Stage.DONE)
                .headSeq(9)
                .firstSeq(3)
                .checkedTo(9)
                .records(5)
                .recordsFrom(Instant.EPOCH)
                .recordsTo(Instant.EPOCH)
                .removed(1)
                .overdue(2)
                .notProvable(3)
                .findings(1)
                .finding(new Finding(AuditChainFindingCode.RECORD_CHANGED, 4, 41L))
                .build();
        Verification v = verification(progress, AuditVerificationStatus.BROKEN);
        when(verifications.get(v.id())).thenReturn(v);

        mvc.perform(get("/audit-chain/verifications/" + v.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BROKEN"))
                .andExpect(jsonPath("$.entries.from").value(3))
                .andExpect(jsonPath("$.entries.to").value(9))
                .andExpect(jsonPath("$.entries.checked").value(7))
                .andExpect(jsonPath("$.entries.removedByRetention").value(2))
                .andExpect(jsonPath("$.records.complete").value(true))
                .andExpect(jsonPath("$.records.removedByRetention").value(1))
                .andExpect(jsonPath("$.records.notChained").value(2))
                .andExpect(jsonPath("$.records.notProvable").value(3))
                .andExpect(jsonPath("$.finding.code").value("RECORD_CHANGED"))
                .andExpect(jsonPath("$.finding.text").value("Audit record 41 is not what entry 4 says it was."));
    }

    @Test
    void aVerificationIsAskedForWithOrWithoutHeads() throws Exception {
        VerificationProgress progress =
                VerificationProgress.builder().stage(Stage.ENTRIES).firstSeq(1).build();
        when(verifications.request(any())).thenReturn(verification(progress, AuditVerificationStatus.RUNNING));

        mvc.perform(post("/audit-chain/verifications"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.entries.from").doesNotExist());
        mvc.perform(post("/audit-chain/verifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"heads\":[{\"entry\":5,\"hash\":\"" + HASH + "\"}]}"))
                .andExpect(status().isCreated());

        verify(verifications).request(List.of());
        verify(verifications).request(List.of(new ChainHead(5, HASH)));
    }
}
