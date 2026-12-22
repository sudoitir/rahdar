package io.github.sudoitir.rahdar.system.rabbitmq;

import io.github.sudoitir.rahdar.platform.broker.PartialArrivals;
import org.springframework.stereotype.Component;

/** RabbitMQ counts what is published to a queue, and not what a dead-letter exchange brings to it. */
@Component
class RabbitMqArrivals implements PartialArrivals {

    @Override
    public String system() {
        return RabbitMqModule.SYSTEM;
    }
}
