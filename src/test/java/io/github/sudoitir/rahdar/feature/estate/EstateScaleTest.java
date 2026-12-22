package io.github.sudoitir.rahdar.feature.estate;

import static io.github.sudoitir.rahdar.support.SyntheticEstate.once;
import static io.github.sudoitir.rahdar.support.SyntheticEstate.p95;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.triage.ConsumerHealthService;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.SyntheticEstate;
import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The first screen of a {@link SyntheticEstate}, and consumer health of its large cluster. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(AdminAuthenticationExtension.class)
class EstateScaleTest extends PostgresIntegrationTest {

    @Autowired
    EstateOverviewService overview;

    @Autowired
    ConsumerHealthService health;

    @Autowired
    JdbcTemplate jdbc;

    private SyntheticEstate synthetic;

    @BeforeAll
    void seed() {
        synthetic = SyntheticEstate.in(jdbc);
    }

    @AfterAll
    void remove() {
        synthetic.remove();
    }

    @Test
    void theFirstScreenOfTheEstateIsQuick() throws Exception {
        assertThat(once("overview, nothing cached", overview::overview)).isLessThan(Duration.ofSeconds(15));
        assertThat(p95("overview", overview::overview)).isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void consumerHealthOfALargeClusterIsQuick() throws Exception {
        assertThat(p95("consumer health", () -> health.page(synthetic.large(), ResourceQuery.of(null, 1, 50, null))))
                .isLessThan(Duration.ofSeconds(4));
    }
}
