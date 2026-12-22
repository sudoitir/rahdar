package io.github.sudoitir.rahdar.feature.resources;

import static io.github.sudoitir.rahdar.support.SyntheticEstate.p95;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.SyntheticEstate;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The subscription lists of a {@link SyntheticEstate} cost a page, not what the cluster or the estate holds. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@ExtendWith(AdminAuthenticationExtension.class)
class SubscriptionListScaleTest extends PostgresIntegrationTest {

    @Autowired
    CrossNodeAggregator lists;

    @Autowired
    EstateSubscriptions estate;

    @Autowired
    JdbcTemplate jdbc;

    private SyntheticEstate synthetic;
    private UUID large;

    @BeforeAll
    void seed() {
        synthetic = SyntheticEstate.in(jdbc);
        large = synthetic.large();
    }

    @AfterAll
    void remove() {
        synthetic.remove();
    }

    private static ResourceQuery query(String q, int page, String sort) {
        return ResourceQuery.of(q, page, 50, sort);
    }

    @Test
    void aPageOfALargeClusterCostsAPage() throws Exception {
        assertThat(lists.subscriptions(large, query(null, 1, "-backlog"), null).count())
                .isEqualTo(SyntheticEstate.QUEUES);

        assertThat(p95("deepest first", () -> lists.subscriptions(large, query(null, 1, "-backlog"), null)))
                .isLessThan(Duration.ofSeconds(2));
        assertThat(p95("search", () -> lists.subscriptions(large, query("queue.77", 1, "name"), null)))
                .isLessThan(Duration.ofSeconds(2));
        assertThat(p95("page 150", () -> lists.subscriptions(large, query(null, 150, "name"), null)))
                .isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void aPageOfTheEstateCostsAPage() throws Exception {
        assertThat(p95("estate, deepest first", () -> estate.list(query(null, 1, "-backlog"), null, null)))
                .isLessThan(Duration.ofSeconds(4));
    }

    @Test
    void theEstateListsItsClustersByName() {
        List<String> names = estate.list(ResourceQuery.of("scale-", 1, 500, null), null, null).data().stream()
                .map(row -> row.cluster().name())
                .toList();

        assertThat(names).isSorted();
    }
}
