package io.github.sudoitir.rahdar.feature.apitokens;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TokenExpiryTest {

    private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");

    @Test
    void daysCountFromTheMomentTheTokenIsMade() {
        assertThat(TokenExpiry.inDays(30).from(NOW, Duration.ofDays(90))).isEqualTo("2027-01-23T10:00:00Z");
        assertThat(TokenExpiry.inDays(90).from(NOW, Duration.ofDays(90))).isEqualTo(NOW.plus(Duration.ofDays(90)));
    }

    @Test
    void theLastDayEndsWithTheMaximumAndLongerIsLeftToBeRefused() {
        assertThat(TokenExpiry.inDays(2).from(NOW, Duration.ofHours(36))).isEqualTo("2026-12-25T22:00:00Z");
        assertThat(TokenExpiry.inDays(3).from(NOW, Duration.ofHours(36))).isEqualTo("2026-12-27T10:00:00Z");
    }

    @Test
    void neitherOrBothIsRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> new TokenExpiry(null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new TokenExpiry(NOW, 1));
    }
}
