package io.github.sudoitir.rahdar.kernel.gate;

import java.util.function.Function;

/**
 * A {@link PublishedOperation} written as its parts.
 *
 * @param resolver checks the current user's permission before anything else, as {@link #resolve} asks
 */
public record PublishedDeclaration<I extends Record, P extends Record>(
        Class<P> paramsType, Class<I> inputType, String description, Function<I, P> resolver)
        implements PublishedOperation<I, P> {

    @Override
    public P resolve(I input) {
        return resolver.apply(input);
    }
}
