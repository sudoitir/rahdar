package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import java.util.function.Function;

/**
 * A change to a cluster's resources that can be run by its type (ADR-0282).
 *
 * @param resolver checks the permission first, then what the cluster can do, and answers the parameters
 */
public record ClusterOperationInput<I extends Record, P extends Record>(
        Class<P> paramsType, Class<I> inputType, String description, Function<I, P> resolver)
        implements PublishedOperation<I, P> {

    @Override
    public P resolve(I input) {
        return resolver.apply(input);
    }
}
