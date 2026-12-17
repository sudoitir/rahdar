package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** A plugin may not send to or register on the broker's advisory topics, and is told why. */
class ActiveMqReservedNamesTest {

    private final ActiveMqReservedNames names = new ActiveMqReservedNames();

    @Test
    void anAdvisoryTopicIsReservedAndNamed() {
        assertThat(names.system()).isEqualTo("activemq");
        assertThat(names.reason("ActiveMQ.Advisory.Connection"))
                .hasValueSatisfying(reason -> assertThat(reason)
                        .contains("ActiveMQ.Advisory.Connection")
                        .contains("ActiveMQ.Advisory.")
                        .contains("advisory topics"));
    }

    @Test
    void anOrdinaryNameAndTheDeadLetterQueueAreNotReserved() {
        assertThat(names.reason("orders")).isEmpty();
        assertThat(names.reason("ActiveMQ.DLQ")).isEmpty();
        assertThat(names.reason(null)).isEmpty();
    }
}
