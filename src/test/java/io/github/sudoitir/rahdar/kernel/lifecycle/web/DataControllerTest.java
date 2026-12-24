package io.github.sudoitir.rahdar.kernel.lifecycle.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedPermissions;
import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.lifecycle.DatabaseLimit;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleService;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleService.Preview;
import io.github.sudoitir.rahdar.kernel.lifecycle.LifecycleService.StoreState;
import io.github.sudoitir.rahdar.kernel.lifecycle.ManagedStore;
import io.github.sudoitir.rahdar.kernel.lifecycle.PurgeEstimate;
import io.github.sudoitir.rahdar.kernel.lifecycle.RegisteredStore;
import io.github.sudoitir.rahdar.kernel.lifecycle.StorageHealthService;
import io.github.sudoitir.rahdar.kernel.lifecycle.StoreDef;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.DetachedPartition;
import io.github.sudoitir.rahdar.kernel.lifecycle.partition.PeriodHolds;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Legal holds are told only to who may know of them (ADR-0305). */
class DataControllerTest {

    private final LifecycleService lifecycle = mock(LifecycleService.class);
    private final PermissionResolver perm = mock(PermissionResolver.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
                    new DataController(lifecycle, mock(StorageHealthService.class), mock(DatabaseLimit.class), perm))
            .build();

    @BeforeEach
    void aHeldTrail() {
        when(lifecycle.preview("audit", "30d"))
                .thenReturn(new Preview(new PurgeEstimate(10, 1000), new HeldRecords.Count(1204, true)));
        ManagedStore store = mock(ManagedStore.class);
        when(store.def())
                .thenReturn(new StoreDef(
                        "audit",
                        "Audit events",
                        List.of("audit_event"),
                        StoreDef.QuotaUnit.ROWS,
                        null,
                        Duration.ofDays(30),
                        null));
        when(lifecycle.stores())
                .thenReturn(List.of(new StoreState(
                        new RegisteredStore("audit", RegisteredStore.CORE, store, null),
                        "90d",
                        0,
                        80,
                        null,
                        null,
                        null,
                        null,
                        List.of(
                                new DetachedPartition("audit_event_p202601", 8192, new PeriodHolds.Held(2, false)),
                                new DetachedPartition("audit_event_p202602", 8192, new PeriodHolds.Held(0, false))))));
    }

    private ResultActions preview() throws Exception {
        return mvc.perform(post("/data/stores/audit/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"retention\":\"30d\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void whoMayHoldReadsWhatHoldsKeep() throws Exception {
        when(perm.can(AuditFeedPermissions.HOLD)).thenReturn(true);

        preview()
                .andExpect(jsonPath("$.heldRows").value(1204))
                .andExpect(jsonPath("$.heldRowsAtLeast").value(true))
                .andExpect(jsonPath("$.keptLonger").value(true));
        mvc.perform(get("/data/stores"))
                .andExpect(
                        jsonPath("$.stores[0].detachedPartitions[0].legalHolds").value(2))
                .andExpect(jsonPath("$.stores[0].detachedPartitions[0].removeStatement")
                        .isEmpty())
                .andExpect(jsonPath("$.stores[0].detachedPartitions[1].removeStatement")
                        .isNotEmpty());
    }

    @Test
    void nobodyElseLearnsOfAHoldAlsoNotFromWhatIsMissing() throws Exception {
        preview()
                .andExpect(jsonPath("$.rows").value(10))
                .andExpect(jsonPath("$.heldRows").isEmpty())
                .andExpect(jsonPath("$.heldRowsAtLeast").value(false))
                .andExpect(jsonPath("$.keptLonger").value(true));
        mvc.perform(get("/data/stores"))
                .andExpect(
                        jsonPath("$.stores[0].detachedPartitions[0].legalHolds").isEmpty())
                .andExpect(jsonPath("$.stores[0].detachedPartitions[0].removeStatement")
                        .isEmpty())
                .andExpect(
                        jsonPath("$.stores[0].detachedPartitions[1].legalHolds").isEmpty())
                .andExpect(jsonPath("$.stores[0].detachedPartitions[1].removeStatement")
                        .isEmpty());
    }
}
