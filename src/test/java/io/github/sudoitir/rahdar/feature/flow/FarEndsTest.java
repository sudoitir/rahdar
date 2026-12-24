package io.github.sudoitir.rahdar.feature.flow;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.flow.FarEnds.Address;
import io.github.sudoitir.rahdar.feature.flow.FarEnds.FarEnd;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FarEndsTest {

    private static final UUID EU = UUID.randomUUID();
    private static final UUID US = UUID.randomUUID();

    private final FarEnds ends = new FarEnds(List.of(
            new Address(EU, "amqp://rabbit-eu.example:5672"),
            new Address(US, "amqp://rabbit-us.example:5672"),
            new Address(EU, "amqp://shared.example:5672"),
            new Address(US, "amqp://shared.example:5672"),
            new Address(US, "amqp://localhost:5672"),
            new Address(EU, "amqp://rabbit_eu:5672"),
            new Address(EU, "amqp://[2001:db8::1]:5672"),
            new Address(EU, "amqp://[0:0:0:0:0:0:0:1]:5672")));

    @ParameterizedTest
    @ValueSource(
            strings = {
                "amqp://rabbit-eu.example:5672/shop orders",
                "amqp://RABBIT-EU.example./shop orders",
                "amqp://rabbit-eu.example orders",
                "amqp://rabbit_eu:5672/shop orders",
                "amqp://[2001:DB8:0:0:0:0:0:1]:5672 orders"
            })
    void findsTheClusterAtItsHostAndPort(String end) {
        FarEnd read = FarEnds.read(end, "/").orElseThrow();

        assertThat(ends.cluster(read, US, true)).contains(EU);
        assertThat(read.name()).isEqualTo("orders");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "amqp://rabbit-eu.example:5673 orders",
                "amqps://rabbit-eu.example orders",
                "amqp://elsewhere.example orders",
                "amqp://shared.example orders",
                "amqp://localhost:5673 orders",
                "amqp://:0 orders"
            })
    void namesNoClusterWhenItIsNotCertain(String end) {
        assertThat(ends.cluster(FarEnds.read(end, "/").orElseThrow(), EU, true)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "amqp://localhost:5672 orders",
                "amqp://[::1]:5672 orders",
                "amqp://[0:0:0:0:0:0:0:1] orders",
                "amqp://127.0.0.1/shop?heartbeat=5 orders",
                "amqp:// orders",
                "amqp:///shop orders",
                "amqp://?heartbeat=5 orders"
            })
    void anAddressOfItsOwnMachineIsItsOwnCluster(String end) {
        FarEnd read = FarEnds.read(end, "/").orElseThrow();

        assertThat(ends.cluster(read, EU, true)).contains(EU);
        assertThat(ends.cluster(read, US, true)).contains(US);
        assertThat(read.vhost()).isEqualTo(end.contains("shop") ? "shop" : "/");
    }

    @Test
    void aShovelWithoutAHostHasLostItAndNamesNoCluster() {
        assertThat(ends.cluster(FarEnds.read("amqp:///shop orders", "/").orElseThrow(), EU, false))
                .isEmpty();
    }

    @Test
    void aNameOnTheLinksOwnClusterIsNoFarEnd() {
        assertThat(FarEnds.read("shop/orders", "/")).isEmpty();
        assertThat(FarEnds.read("orders of today", "/")).isEmpty();
        assertThat(FarEnds.read(null, "/")).isEmpty();
    }
}
