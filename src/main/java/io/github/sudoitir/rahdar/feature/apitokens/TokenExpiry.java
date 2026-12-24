package io.github.sudoitir.rahdar.feature.apitokens;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * When a new token stops working: at an instant, or a number of days after it is made. Exactly one is set. Days are what a
 * person chooses: a request that waited for approval is sent again later, and must still be the request that was approved.
 */
public record TokenExpiry(Instant at, Integer days) {

    public TokenExpiry {
        if ((at == null) == (days == null)) {
            throw new IllegalArgumentException("A token needs an expiry: give either expiresAt or lifetimeDays");
        }
    }

    public static TokenExpiry at(Instant at) {
        return new TokenExpiry(at, null);
    }

    public static TokenExpiry inDays(int days) {
        return new TokenExpiry(null, days);
    }

    /** The instant for a token made now; the last day of the maximum lifetime ends with it. */
    Instant from(Instant now, Duration maxLifetime) {
        if (days == null) {
            return at;
        }
        Instant latest = now.plus(maxLifetime);
        Instant end = now.plus(days, ChronoUnit.DAYS);
        return end.isAfter(latest) && end.minus(1, ChronoUnit.DAYS).isBefore(latest) ? latest : end;
    }
}
