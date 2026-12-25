package io.github.sudoitir.rahdar.feature.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.feature.transfer.TransferService.Reach;
import io.github.sudoitir.rahdar.feature.transfer.TransferService.TransferExecuteParams;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferExecuteRequest;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What the approval gate shows and holds for a transfer, a relay's and a log's (ADR-0179, ADR-0243). */
class TransferGatedOperationsTest {

    private final UUID source = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();
    private final UUID runId = UUID.randomUUID();
    private final TransferService transfers = mock(TransferService.class);
    private final ClusterEnvironmentIndex clusters = mock(ClusterEnvironmentIndex.class);
    private final GatedOperation<TransferExecuteParams> operation =
            new TransferGatedOperations().transferExecuteOperation(transfers, clusters);

    private TransferExecuteParams params(TransferMode mode, UUID targetCluster, String targetQueue) {
        return new TransferExecuteParams(
                source, runId, "hash", mode, "orders", targetCluster, targetQueue, false, List.of("w"), "sub");
    }

    @Test
    void aTransferIsHeldAsDestructiveOnItsSourceClusterAtApproval() {
        when(clusters.labelOf(source)).thenReturn("prod");

        assertThat(operation.type()).isEqualTo("transfer.execute");
        assertThat(operation.version()).isEqualTo(2);
        assertThat(operation.paramsType()).isEqualTo(TransferExecuteParams.class);
        assertThat(operation.traits(params(TransferMode.COPY, target, "x"))).containsExactly(Trait.DESTRUCTIVE);
        assertThat(operation.redactedPaths()).containsExactlyInAnyOrder("/planHash", "/targetClusterId");
        assertThat(operation.scope(params(TransferMode.COPY, target, "x"))).isNotNull();
    }

    @Test
    void aTransferAlsoActsOnTheClusterItGoesTo() {
        UUID environment = UUID.randomUUID();
        when(clusters.environmentOf(target)).thenReturn(environment);

        assertThat(operation.alsoActsOn(params(TransferMode.COPY, target, "x")))
                .containsExactly(OperationScope.cluster(target, environment));
    }

    @Test
    void aLogRunIsSummarisedBySavedWordsAndListedAsACopyOnALog() {
        when(clusters.labelOf(source)).thenReturn("prod");
        when(transfers.logSummary(source, runId)).thenReturn(Optional.of("Copy | the saved words"));

        assertThat(operation.summary(params(TransferMode.COPY, target, "kafka.topic/copy")))
                .isEqualTo("Copy | the saved words");
        assertThat(operation.display(params(TransferMode.COPY, target, "kafka.topic/copy")))
                .containsExactly(
                        DisplayRow.of("Mode", "copy on a log"),
                        DisplayRow.of("From", "orders on prod"),
                        DisplayRow.of("To", "kafka.topic/copy on " + LogTransferService.ANOTHER_CLUSTER));
        assertThat(operation.display(params(TransferMode.COPY, source, null)))
                .contains(DisplayRow.of("To", "the topics they came from on prod"));
    }

    @Test
    void aRelayTransferNamesItsTargetClusterOnlyWhenItIsTheSource() {
        when(clusters.labelOf(source)).thenReturn("prod");
        when(transfers.logSummary(any(), any())).thenReturn(Optional.empty());

        assertThat(operation.summary(params(TransferMode.MOVE, target, "dlq")))
                .isEqualTo("Move messages from queue orders on prod to queue dlq on another cluster");
        assertThat(operation.summary(params(TransferMode.COPY, source, "dlq")))
                .isEqualTo("Copy messages from queue orders on prod to queue dlq on prod");
        assertThat(operation.display(params(TransferMode.MOVE, target, "dlq")))
                .containsExactly(
                        DisplayRow.of("Mode", "move"),
                        DisplayRow.of("From", "orders on prod"),
                        DisplayRow.of("To", "dlq on another cluster"));
        assertThat(operation.display(params(TransferMode.COPY, target, "dlq")).getFirst())
                .isEqualTo(DisplayRow.of("Mode", "copy"));
    }

    @Test
    void theEstimateIsThePreviewedCountAndAnUnknownOneIsHeldAsZeroWithASentence() {
        when(transfers.reach(source, runId)).thenReturn(new Reach(40L, "hash"));
        Effect known = operation.estimate(params(TransferMode.COPY, target, "x"));
        assertThat(known.count()).isEqualTo(40);
        assertThat(known.etag()).isEqualTo("hash");
        assertThat(known.detail()).isNull();

        when(transfers.reach(source, runId)).thenReturn(new Reach(null, "hash"));
        Effect unknown = operation.estimate(params(TransferMode.COPY, target, "x"));
        assertThat(unknown.count()).isZero();
        assertThat(unknown.detail()).contains("not known");
        assertThat(unknown.countUnknown()).isTrue();
        assertThat(known.countUnknown()).isFalse();
    }

    @Test
    void anApprovedTransferRunsWithTheConfirmationItWasHeldWith() {
        operation.replay(params(TransferMode.COPY, target, "x"));

        verify(transfers).executeRun(source, runId, new TransferExecuteRequest("hash", false, List.of("w"), "sub"));
    }
}
