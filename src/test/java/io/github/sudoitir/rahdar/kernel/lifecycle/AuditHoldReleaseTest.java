package io.github.sudoitir.rahdar.kernel.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditRetentionGuard.Plan;
import io.github.sudoitir.rahdar.kernel.auditfeed.HeldRecords;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHolds;
import io.github.sudoitir.rahdar.kernel.core.HeavyRequests;
import io.github.sudoitir.rahdar.kernel.jobs.JobStatus;
import io.github.sudoitir.rahdar.kernel.jobs.JobStatuses;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The count of a release is for the purge whose time is named beside it. What it counts is in {@code AuditStoreTest}. */
class AuditHoldReleaseTest {

    private static final Instant NOW = Instant.parse("2026-12-18T14:00:00Z");
    private static final Instant NEXT = Instant.parse("2026-12-19T03:30:00Z");
    private static final Duration KEPT = Duration.ofDays(90);
    private static final UUID ID = UUID.randomUUID();
    private static final AuditHold RECORDS = new AuditHold(null, null, null, "alice", null, null, null);

    private final LegalHolds holds = mock(LegalHolds.class);
    private final AuditRetentionGuard guard = mock(AuditRetentionGuard.class);
    private final HeldRecords records = mock(HeldRecords.class);
    private final LifecycleRegistry registry = mock(LifecycleRegistry.class);
    private final PurgeStatus status = mock(PurgeStatus.class);
    private final JobStatuses jobs = mock(JobStatuses.class);
    private final HeavyRequests heavy = mock(HeavyRequests.class);
    private final JobStatus housekeeping = mock(JobStatus.class);
    private final AuditHoldRelease release = new AuditHoldRelease(
            holds,
            guard,
            records,
            registry,
            status,
            jobs,
            heavy,
            mock(ActorResolver.class, RETURNS_DEEP_STUBS),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void aHoldAndARetention() {
        when(holds.get(ID)).thenReturn(new LegalHold(ID, "Case 7", RECORDS, null, null, "nadia", NOW, null));
        when(guard.plan()).thenReturn(new Plan(null, NOW.minus(Duration.ofDays(120)), List.of(), List.of(RECORDS)));
        when(registry.retentionValue("audit")).thenReturn("90d");
        when(registry.retention("audit")).thenReturn(Optional.of(KEPT));
        when(status.all()).thenReturn(Map.of());
        when(housekeeping.id()).thenReturn(LifecycleJobs.HOUSEKEEPING);
        when(jobs.all()).thenReturn(List.of(housekeeping));
        when(heavy.run(any(), any(), any()))
                .thenAnswer(call ->
                        call.<Function<HeavyRequests.Run, ?>>getArgument(2).apply(null));
    }

    private Plan counted(Instant cutoff) {
        ArgumentCaptor<Plan> others = ArgumentCaptor.captor();
        verify(records).afterRelease(eq(RECORDS), others.capture(), eq(cutoff));
        return others.getValue();
    }

    @Test
    void countsWithTheAgeThatRecordsHaveWhenTheNextPurgeRuns() {
        when(housekeeping.nextRun()).thenReturn(NEXT);

        AuditHoldRelease.Preview preview = release.preview(ID);

        assertThat(preview.retention().cutoff()).isEqualTo(NEXT.minus(KEPT));
        assertThat(preview.retention().nextPurgeAt()).isEqualTo(NEXT);
        assertThat(counted(NEXT.minus(KEPT)).maxAgeCutoff()).isEqualTo(NEXT.minus(Duration.ofDays(120)));
        assertThat(release.retention().cutoff()).as("what is past it now").isEqualTo(NOW.minus(KEPT));
    }

    @Test
    void countsForNowWhenTheNextPurgeIsUnknownOrOverdue() {
        when(housekeeping.nextRun()).thenReturn(NOW.minusSeconds(60));

        assertThat(release.preview(ID).retention().nextPurgeAt())
                .as("a time that has passed is not the next one")
                .isNull();

        assertThat(counted(NOW.minus(KEPT)).maxAgeCutoff()).isEqualTo(NOW.minus(Duration.ofDays(120)));
    }
}
