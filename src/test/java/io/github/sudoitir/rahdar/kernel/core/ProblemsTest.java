package io.github.sudoitir.rahdar.kernel.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

class ProblemsTest {

    @Test
    void masksCredentialsInDetailAndTitle() {
        ProblemType type = ProblemType.define(
                "credential-in-title",
                "Failed for token=abc123",
                "A type whose title carries a secret.",
                HttpStatus.BAD_GATEWAY);
        ProblemDetail problem =
                Problems.of(type, "Could not connect to tcp://bob:hunter2@broker:61616 with password=hunter2");

        assertThat(problem.getDetail())
                .isEqualTo("Could not connect to tcp://[redacted]@broker:61616 with password=[redacted]");
        assertThat(problem.getTitle()).isEqualTo("Failed for token=[redacted]");
    }

    @Test
    void aRefusedHeavyRequestNamesTheLimitAndWhoseItIs() {
        ProblemDetail own = Problems.heavyLimit(HeavyLimitException.perUser("audit exports", 1));
        ProblemDetail shared = Problems.heavyLimit(HeavyLimitException.installation("audit exports", 2));

        assertThat(own.getStatus()).isEqualTo(429);
        assertThat(own.getDetail()).contains("1 audit exports");
        assertThat(own.getProperties())
                .containsEntry("endpoint", "audit exports")
                .containsEntry("cap", 1)
                .containsEntry("installation", false)
                .containsEntry("retryAfter", Problems.HEAVY_RETRY_AFTER_SECONDS);
        assertThat(shared.getProperties()).containsEntry("installation", true).containsEntry("cap", 2);
    }

    @Test
    void aHeavyReadStoppedAtItsTimeBoundNamesTheBound() {
        ProblemDetail problem =
                Problems.heavyTimeout(new HeavyTimeoutException("audit history reads", Duration.ofSeconds(30)));

        assertThat(problem.getStatus()).isEqualTo(503);
        assertThat(problem.getDetail()).contains("30 seconds").startsWith("Audit history reads");
        assertThat(problem.getProperties()).containsEntry("bound", HeavyRequests.Bound.TIME);
    }
}
