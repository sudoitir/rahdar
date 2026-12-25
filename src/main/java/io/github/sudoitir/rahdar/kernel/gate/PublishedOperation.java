package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.time.Instant;

/**
 * Lets a {@link GatedOperation} be previewed and run by its type, from one endpoint that is the same for every
 * operation, as well as from the endpoint of its own feature. One bean per type; a type without one cannot be run this
 * way, and an operation the requester completes ({@link ExecutionMode#BY_REQUESTER}) may not have one, because its
 * result is a secret only its own endpoint shows.
 *
 * <p>What a caller sends ({@code I}) and what the operation runs with ({@code P}) are separate records, because the
 * parameters hold what the feature worked out itself: the state it saw, and whether the change destroys anything. A
 * caller who could send those could slip a change past a policy.
 *
 * @param <I> what a caller sends: a record of strings, numbers, booleans, enums, ids, lists, maps and such records
 * @param <P> the parameters of the operation
 */
@PluginApi
public interface PublishedOperation<I extends Record, P extends Record> {

    /** The parameters of the {@link GatedOperation} this runs. */
    Class<P> paramsType();

    Class<I> inputType();

    /** One sentence for whoever chooses an operation: what it does, and what is lost. */
    String description();

    /** Whether what it changes can usually be put back afterwards, which a preview says before anyone runs it. */
    default boolean reversible() {
        return false;
    }

    /**
     * The parameters for this input. It checks the current user's permission before anything else, the same one the
     * operation's own endpoint checks: nothing after it does so again before the effect is shown.
     */
    P resolve(I input);

    /**
     * Called when running it by type was held for approval, for a feature that has to keep something the approved
     * request will need, such as a preview that would expire first.
     *
     * @param expiresAt when the request expires if nobody decides it
     */
    default void held(P params, Instant expiresAt) {}
}
