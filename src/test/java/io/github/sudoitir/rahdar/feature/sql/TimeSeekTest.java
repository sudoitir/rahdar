package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Where a log is read from: only a bound that every matching message must satisfy may move the start. */
class TimeSeekTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");

    private final SqlQueryParser parser = new SqlQueryParser();

    private Instant bound(String where) {
        return TimeSeek.lowerBound(
                parser.parse("SELECT * FROM q WHERE " + where).where(), NOW);
    }

    @Test
    void noWhereClauseGivesNoBound() {
        assertThat(TimeSeek.lowerBound(null, NOW)).isNull();
        assertThat(TimeSeek.lowerBound(parser.parse("SELECT * FROM q").where(), NOW))
                .isNull();
    }

    @Test
    void aRelativeLowerBoundReachesBackFromNow() {
        assertThat(bound("timestamp > now() - interval '1 hour'")).isEqualTo(NOW.minusSeconds(3600));
        assertThat(bound("timestamp >= now() - interval '10 minutes'")).isEqualTo(NOW.minusSeconds(600));
    }

    @Test
    void anEpochMillisecondBoundIsTakenAsWritten() {
        assertThat(bound("timestamp >= 1766224800000")).isEqualTo(Instant.ofEpochMilli(1_766_224_800_000L));
        assertThat(bound("timestamp = 1766224800000")).isEqualTo(Instant.ofEpochMilli(1_766_224_800_000L));
    }

    @Test
    void anUpperBoundGivesNothingToSeekTo() {
        assertThat(bound("timestamp < now() - interval '1 hour'")).isNull();
        assertThat(bound("timestamp <= 1766224800000")).isNull();
    }

    @Test
    void aBoundOnAnotherColumnIsNotATimeBound() {
        assertThat(bound("priority > 4")).isNull();
    }

    @Test
    void betweenBoundsFromItsLowEndUnlessNegated() {
        assertThat(bound("timestamp BETWEEN 1766224800000 AND 1766228400000"))
                .isEqualTo(Instant.ofEpochMilli(1_766_224_800_000L));
        assertThat(bound("timestamp NOT BETWEEN 1766224800000 AND 1766228400000"))
                .isNull();
    }

    @Test
    void ofSeveralConjunctsTheLatestBoundWins() {
        assertThat(
                        bound(
                                "priority > 4 AND timestamp > now() - interval '1 hour' AND timestamp > now() - interval '5 minutes'"))
                .isEqualTo(NOW.minusSeconds(300));
    }

    @Test
    void aBoundUnderOrOrNotBoundsNothing() {
        assertThat(bound("timestamp > now() - interval '1 hour' OR priority > 4"))
                .isNull();
        assertThat(bound("NOT timestamp > now() - interval '1 hour'")).isNull();
    }

    @Test
    void aTextValueGivesNoBound() {
        assertThat(bound("timestamp > 'yesterday'")).isNull();
    }
}
