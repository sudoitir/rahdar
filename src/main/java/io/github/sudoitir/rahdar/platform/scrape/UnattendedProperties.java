package io.github.sudoitir.rahdar.platform.scrape;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * How much a queue that needs no consumers may hold before it is trouble all the same (ADR-0293).
 *
 * @param quietUpTo the most messages a dead-letter or expiry queue may hold and still be left alone. Such a queue has no
 *     retention of its own on Artemis and ActiveMQ Classic: it grows until the broker blocks its producers.
 */
@ConfigurationProperties(prefix = "rahdar.consumer-health")
public record UnattendedProperties(@DefaultValue("100000") long quietUpTo) {}
