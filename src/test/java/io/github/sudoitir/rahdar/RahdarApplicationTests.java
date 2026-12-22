package io.github.sudoitir.rahdar;

import io.github.sudoitir.rahdar.support.PostgresImage;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Smoke test: the Spring context loads and Liquibase applies the full changelog
 * (through {@code 008-node-ha-state.sql}) cleanly against a real PostgreSQL. If
 * this stays green, the schema and wiring are sound.
 */
@SpringBootTest
@Testcontainers
class RahdarApplicationTests {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(PostgresImage.NAME);

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        // base64 of 32 bytes — SecretVault refuses to start without it.
        registry.add("rahdar.secret-key", () -> "YXJ0ZW1pcy1zdHVkaW8tdGVzdC1rZXktMzJieXRlcyE=");
        registry.add("rahdar.ha.drain-delay", () -> "0s");
    }

    @Test
    void contextLoads() {}
}
