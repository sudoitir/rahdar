package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.List;
import java.util.Set;

/**
 * What a provider is asked to decide on.
 *
 * @param mode whether this is a preview or a submission
 * @param type the operation type
 * @param typeVersion its {@link GatedOperation#version()}
 * @param params the canonical parameters with {@link GatedOperation#redactedPaths()} redacted
 * @param paramsHash stands for the exact request, in hex: the same for the same request of the same requester, in
 *     every preview, submission and held view of it, until the installation's key is rotated. A keyed digest, so it
 *     cannot be worked out from the parameters; it is not {@link CanonicalJson#hash}
 * @param effect what it would do; its {@code etag} is a keyed digest of the state key, equal while that is
 */
@PluginApi
public record GateRequest(
        Mode mode,
        String type,
        int typeVersion,
        Set<Trait> traits,
        ExecutionMode executionMode,
        OperationScope scope,
        String summary,
        List<DisplayRow> display,
        String params,
        String paramsHash,
        Effect effect,
        Requester requester) {

    public GateRequest {
        traits = Set.copyOf(traits);
        display = List.copyOf(display);
    }

    public enum Mode {
        /** A screen asks what would happen; nothing is held or run. */
        PREVIEW,
        /** The operation was submitted; a hold stores it. */
        SUBMIT
    }
}
