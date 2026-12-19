package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Limits read in words with their unit, whatever their size. */
class KafkaQuotaWordsTest {

    @Test
    void byteRatesReadInBinaryUnits() {
        assertThat(KafkaQuotaWords.value("producer_byte_rate", 1_048_576.0)).isEqualTo("1 MiB/s");
        assertThat(KafkaQuotaWords.value("producer_byte_rate", 524_288.0)).isEqualTo("512 KiB/s");
        assertThat(KafkaQuotaWords.value("producer_byte_rate", 1_000_000.0)).isEqualTo("976.56 KiB/s");
        assertThat(KafkaQuotaWords.value("consumer_byte_rate", null)).isEqualTo("no limit");
    }

    @Test
    void otherLimitsKeepTheirOwnUnit() {
        assertThat(KafkaQuotaWords.value("request_percentage", 12.5)).isEqualTo("12.5%");
        assertThat(KafkaQuotaWords.value("controller_mutation_rate", 5.0)).isEqualTo("5/s");
        assertThat(KafkaQuotaWords.value("connection_creation_rate", 0.1)).isEqualTo("0.1/s");
    }

    @Test
    void aDoubleThatHasNoExactDecimalReadsAsTheNumberItWasWrittenAs() {
        assertThat(KafkaQuotaWords.value("controller_mutation_rate", 0.1 + 0.2)).isEqualTo("0.3/s");
        assertThat(KafkaQuotaWords.value("connection_creation_rate", 1.0 / 3)).isEqualTo("0.33/s");
        assertThat(KafkaQuotaWords.value("producer_byte_rate", 0.1)).isEqualTo("0.1 B/s");
    }

    @Test
    void aVeryLargeOrVeryFineValueIsFormattedWithoutBlowingUp() {
        assertThat(KafkaQuotaWords.value("controller_mutation_rate", 1e30))
                .isEqualTo("1000000000000000000000000000000/s");
        assertThat(KafkaQuotaWords.value("controller_mutation_rate", 123456789012345.5))
                .isEqualTo("123456789012345.5/s");
        assertThat(KafkaQuotaWords.value("controller_mutation_rate", 1.0000001)).isEqualTo("1/s");
        assertThat(KafkaQuotaWords.value("producer_byte_rate", 1e300)).endsWith("TiB/s");
    }
}
