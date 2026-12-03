package io.github.sudoitir.rahdar.feature.messages;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The bounds of reading a log by filter and by tail (ADR-0241).
 *
 * @param logFilterScanCap how many records one filtered page may read, across every partition, before it stops and
 *     says where the next page resumes
 * @param tailInterval how often a followed log is polled
 */
@ConfigurationProperties(prefix = "rahdar.messages")
public record MessageProperties(
        @DefaultValue("5000") long logFilterScanCap,
        @DefaultValue("1s") Duration tailInterval) {

    public MessageProperties {
        if (logFilterScanCap < 1) {
            logFilterScanCap = 1;
        }
        if (tailInterval.compareTo(Duration.ofMillis(200)) < 0) {
            tailInterval = Duration.ofMillis(200);
        }
    }
}
