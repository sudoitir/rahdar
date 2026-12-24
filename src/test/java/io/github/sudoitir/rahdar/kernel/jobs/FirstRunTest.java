package io.github.sudoitir.rahdar.kernel.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.support.SimpleTriggerContext;

class FirstRunTest {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void theFirstRunComesSoonAndTheNextOnesKeepTheInterval() {
        ScheduledJob job = ScheduledJob.fixedDelay(
                        "map", "flow", ScheduledJob.Scope.INSTANCE, () -> Duration.ofMinutes(10), () -> {})
                .withFirstRunAfter(Duration.ofMinutes(1));
        SimpleTriggerContext context = new SimpleTriggerContext(Clock.fixed(START, ZoneOffset.UTC));

        assertThat(job.trigger().nextExecution(context)).isEqualTo(START.plusSeconds(60));

        Instant ended = START.plusSeconds(90);
        context.update(START.plusSeconds(60), START.plusSeconds(60), ended);
        assertThat(job.trigger().nextExecution(context)).isEqualTo(ended.plus(Duration.ofMinutes(10)));
    }
}
