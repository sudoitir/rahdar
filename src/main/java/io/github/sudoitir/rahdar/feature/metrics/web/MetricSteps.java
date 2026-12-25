package io.github.sudoitir.rahdar.feature.metrics.web;

import java.time.Duration;
import java.time.format.DateTimeParseException;

/** Reads the bucket width of a request. */
final class MetricSteps {

    private MetricSteps() {}

    static Duration parse(String step) {
        try {
            return Duration.parse(step);
        } catch (DateTimeParseException | ArithmeticException e) {
            throw new IllegalArgumentException("step must be an ISO-8601 duration such as PT5M", e);
        }
    }
}
