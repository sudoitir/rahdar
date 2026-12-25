package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedOperations.OffsetResetInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedOperations.QuotaInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedOperations.TopicConfigInput;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/** A Kafka operation that can be run by its type, on a Kafka cluster that has the feature it needs. */
record KafkaPublished<I extends Record, P extends Record>(
        Class<P> paramsType,
        Class<I> inputType,
        Function<I, UUID> cluster,
        ClusterFeatureGuard guard,
        Optional<String> feature,
        String description,
        Function<I, P> resolver)
        implements PublishedOperation<I, P> {

    /** These offer a way back when they run ({@link io.github.sudoitir.rahdar.kernel.gate.WayBack}). */
    private static final Set<Class<?>> REVERSIBLE =
            Set.of(OffsetResetInput.class, TopicConfigInput.class, QuotaInput.class);

    @Override
    public boolean reversible() {
        return REVERSIBLE.contains(inputType);
    }

    @Override
    public P resolve(I input) {
        UUID id = cluster.apply(input);
        guard.requireSystem(id, KafkaModule.SYSTEM);
        feature.ifPresent(needed -> guard.require(id, needed));
        return resolver.apply(input);
    }
}
