package io.github.sudoitir.rahdar.feature.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunEntity;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunRepository;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.clusters.CapabilityLedger;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A plan hash starts only the caller's own preview of it (ADR-0243). */
class TransferServiceByPlanTest {

    private final UUID cluster = UUID.randomUUID();
    private final TransferRunRepository runs = mock(TransferRunRepository.class);
    private final OperatorHandoff handoff = mock(OperatorHandoff.class);
    private final LogTransferService logs = mock(LogTransferService.class);
    private final TransferService service = new TransferService(
            runs,
            mock(TransferRunMapper.class),
            mock(TransferRunner.class),
            mock(TransferNodes.class),
            mock(ClusterDirectory.class),
            mock(CapabilityLedger.class),
            mock(QueueLocator.class),
            mock(ClusterAccessGuard.class),
            mock(PermissionResolver.class),
            handoff,
            mock(AuditService.class),
            mock(SettingsService.class),
            JsonMapper.builder().build(),
            mock(ReplicaRegistry.class),
            mock(OperationGate.class),
            mock(ResourceIdTexts.class),
            logs);

    private void signedInAs(String username) {
        when(handoff.capture()).thenReturn(new Operator(null, new Actor(username, null, null, null, null), null));
    }

    @Test
    void anotherUsersPlanHashIsNotFoundLikeAnUnknownPlan() {
        signedInAs("bob");
        when(runs.findBySourceClusterIdAndPlanHashAndStateAndUsernameOrderByCreatedAtDescIdAsc(
                        cluster, "hash", TransferState.PREVIEWED, "bob"))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.executeByPlan(cluster, "hash"))
                .isInstanceOfSatisfying(
                        ConflictException.class, e -> assertThat(e.slug()).isEqualTo("stale-preview"));
        verify(runs)
                .findBySourceClusterIdAndPlanHashAndStateAndUsernameOrderByCreatedAtDescIdAsc(
                        cluster, "hash", TransferState.PREVIEWED, "bob");
        verify(logs, never()).execute(any(), any(), any());
    }

    @Test
    void theCallersOwnPreviewRunsWithItsOwnWarningsAcknowledged() {
        signedInAs("alice");
        TransferRunEntity mine = mock(TransferRunEntity.class);
        when(mine.log()).thenReturn(true);
        when(runs.findBySourceClusterIdAndPlanHashAndStateAndUsernameOrderByCreatedAtDescIdAsc(
                        cluster, "hash", TransferState.PREVIEWED, "alice"))
                .thenReturn(List.of(mine));
        when(logs.findings(mine)).thenReturn(List.of());

        service.executeByPlan(cluster, "hash");

        verify(logs).execute(any(), any(), any());
    }
}
