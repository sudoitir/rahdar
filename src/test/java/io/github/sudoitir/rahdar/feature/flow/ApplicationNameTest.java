package io.github.sudoitir.rahdar.feature.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import io.github.sudoitir.rahdar.feature.flow.ApplicationName.By;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ApplicationNameTest {

    @ParameterizedTest
    @CsvSource({
        "billing-service, billing-service",
        "billing-3f2b8c1e-9d4a-4c55-8a10-0b1c2d3e4f50, billing",
        "orders-eu-1, orders-eu-1",
        "rabbitConnectionFactory#6c2ed0cd:0, rabbitConnectionFactory",
        "order#service, order#service",
    })
    void keepsWhatStaysTheSameAcrossConnections(String clientId, String name) {
        assertThat(ApplicationName.of(clientId, "app", "10.0.0.5")).isEqualTo(new ApplicationName(name, By.CLIENT_ID));
    }

    @ParameterizedTest
    @CsvSource({
        "10.0.0.5:51234 -> 10.0.0.9:5672",
        "ID:web-7-41873-1700000000000-0:1",
        "3f2b8c1e-9d4a-4c55-8a10-0b1c2d3e4f50",
        "ID:3f2b8c1e-9d4a-4c55-8a10-0b1c2d3e4f50:1",
    })
    void namesAClientWithAMadeUpIdByItsUser(String clientId) {
        assertThat(ApplicationName.of(clientId, "app", "10.0.0.5")).isEqualTo(new ApplicationName("app", By.USER));
    }

    @Test
    void fallsBackToTheHostAndThenToNothing() {
        assertThat(ApplicationName.of("", " ", "10.0.0.5")).isEqualTo(new ApplicationName("10.0.0.5", By.HOST));
        assertThat(ApplicationName.of(null, null, null)).isEqualTo(new ApplicationName("", By.NOTHING));
    }

    @ParameterizedTest
    @ValueSource(strings = {"a:1", "-1", "#a", "-1-1", ": -> "})
    void aLongIdMadeToBeSlowIsNamedAtOnce(String part) {
        String id = "ID:" + part.repeat(200_000);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> ApplicationName.of(id, "app", null));
    }
}
