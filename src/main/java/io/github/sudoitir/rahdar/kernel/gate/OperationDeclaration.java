package io.github.sudoitir.rahdar.kernel.gate;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A {@link GatedOperation} written as its parts, for a change that is at its first version and runs once approved.
 *
 * @param redactedPaths what approvers do not see of the parameters; left out when they hold no secret
 * @param estimate checks the current user's permission before it reads anything
 * @param replay checks the permission again, and that nothing changed since the request
 */
public record OperationDeclaration<P extends Record>(
        String type,
        Class<P> paramsType,
        Set<String> redactedPaths,
        Function<P, Set<Trait>> traitsOf,
        Function<P, OperationScope> scopeOf,
        Function<P, String> summaryOf,
        Function<P, List<DisplayRow>> displayOf,
        Function<P, Effect> estimate,
        Consumer<P> replay)
        implements GatedOperation<P> {

    public OperationDeclaration(
            String type,
            Class<P> paramsType,
            Function<P, Set<Trait>> traitsOf,
            Function<P, OperationScope> scopeOf,
            Function<P, String> summaryOf,
            Function<P, List<DisplayRow>> displayOf,
            Function<P, Effect> estimate,
            Consumer<P> replay) {
        this(type, paramsType, Set.of(), traitsOf, scopeOf, summaryOf, displayOf, estimate, replay);
    }

    @Override
    public int version() {
        return 1;
    }

    @Override
    public Set<Trait> traits(P params) {
        return traitsOf.apply(params);
    }

    @Override
    public ExecutionMode mode() {
        return ExecutionMode.ON_APPROVAL;
    }

    @Override
    public OperationScope scope(P params) {
        return scopeOf.apply(params);
    }

    @Override
    public String summary(P params) {
        return summaryOf.apply(params);
    }

    @Override
    public List<DisplayRow> display(P params) {
        return displayOf.apply(params);
    }

    @Override
    public Effect estimate(P params) {
        return estimate.apply(params);
    }

    @Override
    public void replay(P params) {
        replay.accept(params);
    }
}
