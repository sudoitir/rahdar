package io.github.sudoitir.rahdar.feature.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What a name in a metric query matches. */
class SeriesQueryServiceTest {

    @ParameterizedTest
    @CsvSource({
        "order,       eu.Orders.in, true",
        "order,       billing.in,   false",
        "eu.*,        eu.orders.in, true",
        "eu.*,        us.eu.orders, false",
        "*.in,        eu.orders.in, true",
        "*.in,        eu.orders.int, false",
        "EU*orders*,  eu.orders.in, true",
        "'\"orders\"',  orders,       true",
        "'\"orders\"',  orders.eu,    false",
        "'\"a*\"',      ab,           false",
        "*,           anything,     true",
        "**,          anything,     true",
        "ab*ba,       aba,          false",
        "ab*ba,       abba,         true",
        "a*b*c,       a-c-b,        false",
        "eu.o*,       euxorders,    false",
    })
    void aNameIsAPartAndWithAStarAPattern(String wanted, String name, boolean matches) {
        assertThat(SeriesQueryService.matcher(wanted).test(name)).isEqualTo(matches);
    }

    @Test
    void noNameMatchesEverythingWithoutAsking() {
        assertThat(SeriesQueryService.matcher(null)).isNull();
        assertThat(SeriesQueryService.matcher("  ")).isNull();
    }
}
