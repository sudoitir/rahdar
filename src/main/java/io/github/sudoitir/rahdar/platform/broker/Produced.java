package io.github.sudoitir.rahdar.platform.broker;

/** Where a produced record landed, when the system says: both are null when the broker did not report it. */
public record Produced(Integer partition, Long offset) {

    public static Produced notReported() {
        return new Produced(null, null);
    }
}
