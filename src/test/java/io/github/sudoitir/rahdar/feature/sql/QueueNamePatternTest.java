package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class QueueNamePatternTest {

    @Test
    void kafkaAndRabbitMqStarsReadAnyCharacters() {
        assertThat(QueueNamePattern.matches("rabbitmq", "orders*", "orders-eu.paid"))
                .isTrue();
        assertThat(QueueNamePattern.matches("kafka", "*-eu", "orders-eu")).isTrue();
        assertThat(QueueNamePattern.matches("kafka", "*-eu", "orders-us")).isFalse();
    }

    @Test
    void classicStarIsOneSegmentAndGreaterThanIsTheRest() {
        assertThat(QueueNamePattern.matches("activemq", "orders.>", "orders.eu.paid"))
                .isTrue();
        assertThat(QueueNamePattern.matches("activemq", "orders.*", "orders.eu.paid"))
                .isFalse();
        assertThat(QueueNamePattern.matches("activemq", "orders.*.paid", "orders.eu.paid"))
                .isTrue();
    }

    @Test
    void artemisStarIsOneWordAndHashIsAnyNumberOfWords() {
        assertThat(QueueNamePattern.matches("artemis", "orders.*", "orders.eu.paid"))
                .isFalse();
        assertThat(QueueNamePattern.matches("artemis", "orders.#", "orders.eu.paid"))
                .isTrue();
        assertThat(QueueNamePattern.matches(null, "orders.*", "orders.eu")).isTrue();
    }

    @Test
    @Timeout(2)
    void aPatternOfManyStarsOnALongNameFinishesQuickly() {
        String name = "a".repeat(50_000);
        long start = System.nanoTime();
        assertThat(QueueNamePattern.matches("rabbitmq", "*a*a*a*a*a*a*a*b", name))
                .isFalse();
        assertThat(QueueNamePattern.matches("kafka", "***a***a**b", name)).isFalse();
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(2));
    }
}
