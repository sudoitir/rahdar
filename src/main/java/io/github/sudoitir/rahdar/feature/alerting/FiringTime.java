package io.github.sudoitir.rahdar.feature.alerting;

import java.time.Instant;

/**
 * Which alerts of the history to list: the ones that were firing at some moment between two instants, so one that
 * started before and was still open counts. Either end may be null, which leaves that side open.
 */
public record FiringTime(Instant from, Instant to) {

    static final FiringTime ANY = new FiringTime(null, null);
}
