package io.github.sudoitir.rahdar.system.kafka;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;

/** Quota limits in words an operator reads: the limit's name and its value with a unit. */
final class KafkaQuotaWords {

    private static final Map<String, String> NAMES = Map.of(
            "producer_byte_rate", "producer byte rate",
            "consumer_byte_rate", "consumer byte rate",
            "request_percentage", "request percentage",
            "controller_mutation_rate", "controller mutation rate",
            "connection_creation_rate", "connection creation rate");

    private static final String[] BYTE_UNITS = {"B/s", "KiB/s", "MiB/s", "GiB/s", "TiB/s"};

    private KafkaQuotaWords() {}

    static String name(String key) {
        return NAMES.getOrDefault(key, key.replace('_', ' '));
    }

    /** A value with its unit: byte rates in binary multiples, a percentage, other rates per second. */
    static String value(String key, Double value) {
        if (value == null) {
            return "no limit";
        }
        if (key.endsWith("_byte_rate")) {
            double scaled = value;
            int unit = 0;
            while (scaled >= 1024 && unit < BYTE_UNITS.length - 1) {
                scaled /= 1024;
                unit++;
            }
            return number(scaled) + " " + BYTE_UNITS[unit];
        }
        if ("request_percentage".equals(key)) {
            return number(value) + "%";
        }
        return number(value) + "/s";
    }

    private static String number(double value) {
        if (value == Math.rint(value)) {
            return BigDecimal.valueOf(value).toBigInteger().toString();
        }
        String text = String.format(Locale.ROOT, "%.2f", value);
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == '0') {
            end--;
        }
        return text.charAt(end - 1) == '.' ? text.substring(0, end - 1) : text.substring(0, end);
    }
}
