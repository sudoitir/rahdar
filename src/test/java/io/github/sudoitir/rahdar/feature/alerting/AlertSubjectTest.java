package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AlertSubjectTest {

    @Test
    void aKeyNamesASubscriptionANodeBothOrNeither() {
        UUID node = UUID.randomUUID();
        assertThat(AlertSubject.of("subscription:orders/eu")).isEqualTo(new AlertSubject("orders/eu", null));
        assertThat(AlertSubject.of("node:" + node)).isEqualTo(new AlertSubject(null, node));
        assertThat(AlertSubject.of("node:" + node + "/subscription:a/b")).isEqualTo(new AlertSubject("a/b", node));
        assertThat(AlertSubject.of("setup:NO_BACKUP:node:" + node)).isEqualTo(new AlertSubject(null, null));
    }
}
