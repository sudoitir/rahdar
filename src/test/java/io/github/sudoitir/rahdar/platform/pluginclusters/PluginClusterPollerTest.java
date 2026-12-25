package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PluginClusterPollerTest {

    private static final Duration MINUTE = Duration.ofMinutes(1);

    @Test
    void oneThatDoesNotAnswerIsAskedLessOftenUpToALimit() {
        Duration every = Duration.ofSeconds(20);
        assertThat(PluginClusterPoller.later(every, 1, MINUTE)).isEqualTo(every);
        assertThat(PluginClusterPoller.later(every, 2, MINUTE)).isEqualTo(Duration.ofSeconds(40));
        assertThat(PluginClusterPoller.later(every, 3, MINUTE)).isEqualTo(MINUTE);
        assertThat(PluginClusterPoller.later(every, 5000, MINUTE)).isEqualTo(MINUTE);
        assertThat(PluginClusterPoller.later(Duration.ofHours(1), 3, MINUTE)).isEqualTo(Duration.ofHours(1));
    }

    @Test
    void oneThatRefusesTheSignInIsAskedFarLessOftenFromTheFirstTime() {
        assertThat(PluginClusterPoller.afterFailure(Duration.ofSeconds(10), 1, true))
                .isEqualTo(Duration.ofMinutes(5));
        assertThat(PluginClusterPoller.afterFailure(Duration.ofHours(1), 1, true))
                .isEqualTo(Duration.ofHours(1));
        assertThat(PluginClusterPoller.afterFailure(Duration.ofSeconds(10), 1, false))
                .isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void noSecretIsPrinted() {
        assertThat(ClusterConfig.of(Map.of("address", "a"), Map.of("auth.password", "hunter2"))
                        .toString())
                .contains("address", "auth.password")
                .doesNotContain("hunter2");
    }
}
