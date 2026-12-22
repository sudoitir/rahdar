package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.gate.AuthKind;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.PolicyRef;
import io.github.sudoitir.rahdar.kernel.gate.Requester;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * One {@code held_operation} row as {@link HeldStore} reads it.
 *
 * @param alsoClusterIds the other clusters it acts on, for telling people and never for deciding: {@link RequestApprovers}
 *     works them out from the sealed parameters. {@code null} when they are not known, as for a request of an earlier release
 */
record HeldRow(
        UUID id,
        String type,
        int typeVersion,
        HeldState state,
        ExecutionMode mode,
        AuthKind authKind,
        String providerId,
        UUID requesterId,
        String requesterUsername,
        UUID tokenId,
        String tokenName,
        UUID approverId,
        String approverUsername,
        String summary,
        String approverHint,
        String decisionReason,
        String outcomeDetail,
        Set<Trait> traits,
        String params,
        List<DisplayRow> display,
        Effect effect,
        PolicyRef policy,
        byte[] paramsHash,
        byte[] sealedPayload,
        byte[] sealedDecision,
        UUID clusterId,
        UUID environmentId,
        List<UUID> alsoClusterIds,
        Instant requestedAt,
        Instant expiresAt,
        Instant decidedAt,
        Instant runDeadline,
        Instant claimedAt,
        UUID claimedBy,
        Instant finishedAt,
        long requestAuditId,
        int version) {

    /** A row is the same row at the same version; the sealed bytes are neither compared nor printed. */
    @Override
    public boolean equals(Object other) {
        return other instanceof HeldRow that && id.equals(that.id) && version == that.version;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, version);
    }

    @Override
    public String toString() {
        return "HeldRow[id=" + id + ", type=" + type + ", state=" + state + ", version=" + version + "]";
    }

    /** The stored hash. It never leaves this server: {@link Seals#shownHash} stands for it. */
    String paramsHashHex() {
        return HexFormat.of().formatHex(paramsHash);
    }

    Requester requester() {
        return new Requester(requesterId, requesterUsername, authKind, tokenId);
    }

    OperationScope scope() {
        return new OperationScope(clusterId, environmentId);
    }

    /** The link to the request's page in the console. */
    String link() {
        return "/operations/" + id;
    }

    /**
     * @param shownHash what stands for {@link #paramsHashHex()} outside this server ({@link Seals#view})
     * @param shownEffect the effect with what stands for its state key
     */
    HeldOperationView view(String shownHash, Effect shownEffect) {
        return new HeldOperationView(
                id,
                type,
                typeVersion,
                state,
                mode,
                traits,
                scope(),
                summary,
                display,
                params,
                shownHash,
                shownEffect,
                policy,
                requester(),
                approverId,
                approverUsername,
                decisionReason,
                outcomeDetail,
                requestedAt,
                expiresAt,
                decidedAt,
                finishedAt);
    }
}
