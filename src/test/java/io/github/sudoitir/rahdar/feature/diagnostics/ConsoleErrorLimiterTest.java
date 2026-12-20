package io.github.sudoitir.rahdar.feature.diagnostics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** The windows and the dropped-report summary, driven by a fixed clock (ADR-0271). */
class ConsoleErrorLimiterTest {

    private final ConsoleErrorLog log = mock(ConsoleErrorLog.class);

    private ConsoleErrorLimiter at(String instant) {
        return new ConsoleErrorLimiter(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC), log);
    }

    @Test
    void theEleventhReportOfASessionIsRefusedWithTheSecondsToTheEndOfTheWindow() {
        ConsoleErrorLimiter limiter = at("2026-12-19T10:00:20Z");
        for (int i = 0; i < 10; i++) {
            assertThat(limiter.admit("s:1")).isEmpty();
        }
        assertThat(limiter.admit("s:1")).hasValueSatisfying(r -> {
            assertThat(r.scope()).isEqualTo("the session");
            assertThat(r.retryAfterSeconds()).isEqualTo(40);
        });
        assertThat(limiter.admit("s:2")).isEmpty();
    }

    @Test
    void theHundredAndTwentyFirstReportOfTheReplicaIsRefusedWhateverTheSession() {
        ConsoleErrorLimiter limiter = at("2026-12-19T10:00:00Z");
        for (int i = 0; i < 120; i++) {
            assertThat(limiter.admit("s:" + i)).isEmpty();
        }
        assertThat(limiter.admit("s:fresh"))
                .hasValueSatisfying(r -> assertThat(r.scope()).isEqualTo("the replica"));
    }

    @Test
    void aNewWindowStartsAtZero() {
        Instant start = Instant.parse("2026-12-19T10:00:59Z");
        ConsoleErrorLimiter first = new ConsoleErrorLimiter(Clock.fixed(start, ZoneOffset.UTC), log);
        for (int i = 0; i < 10; i++) {
            first.admit("s:1");
        }
        assertThat(first.admit("s:1")).isPresent();
        ConsoleErrorLimiter next = at("2026-12-19T10:01:00Z");
        assertThat(next.admit("s:1")).isEmpty();
    }

    @Test
    void theSummaryNamesTheDroppedCountOnceAndNothingWhenNothingWasDropped() {
        ConsoleErrorLimiter limiter = at("2026-12-19T10:00:00Z");
        limiter.summarise();
        verify(log, never()).dropped(anyInt());
        for (int i = 0; i < 13; i++) {
            limiter.admit("s:1");
        }
        limiter.summarise();
        verify(log).dropped(3);
        limiter.summarise();
        verify(log).dropped(3);
    }
}
