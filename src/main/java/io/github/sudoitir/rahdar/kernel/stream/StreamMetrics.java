package io.github.sudoitir.rahdar.kernel.stream;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@code rahdar.stream.clients}: the event streams open on this instance, across every cluster; and
 * {@code rahdar.sse.subscribers}, the same split by {@code level}, a cluster's own stream or an estate stream.
 */
@Component
@RequiredArgsConstructor
class StreamMetrics implements MeterBinder {

    private final SseHub hub;

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("rahdar.stream.clients", hub, SseHub::clientCount)
                .description("Event stream clients connected to this instance")
                .register(registry);
        Gauge.builder("rahdar.sse.subscribers", hub, SseHub::clientCount)
                .tag("level", "cluster")
                .description("Open event streams by level")
                .register(registry);
        Gauge.builder("rahdar.sse.subscribers", hub, SseHub::estateClientCount)
                .tag("level", "estate")
                .description("Open event streams by level")
                .register(registry);
    }
}
