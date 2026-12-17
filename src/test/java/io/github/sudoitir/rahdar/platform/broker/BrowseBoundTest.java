package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.access.Remedy;
import io.github.sudoitir.openbroker.messaging.BrowseBound;
import io.github.sudoitir.openbroker.messaging.BrowsePage;
import io.github.sudoitir.openbroker.messaging.Count;
import io.github.sudoitir.openbroker.messaging.Denominator;
import io.github.sudoitir.openbroker.messaging.Total;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** A browse the broker bounded says so, with the setting that widens it; an unbounded one says nothing. */
class BrowseBoundTest {

    private static BrowsePage page(Optional<BrowseBound> bound) {
        return new BrowsePage(List.of(), Optional.empty(), new Total(Denominator.ALL, Count.exact(5_000)), bound);
    }

    @Test
    void aBoundedPageCarriesTheLimitAndTheSettingThatWidensIt() {
        BrowseBound bound = new BrowseBound(
                "The broker returns at most 400 messages of a browse.",
                Optional.of(new Remedy(
                        "Raise maxBrowsePageSize in the destination policy.",
                        "<policyEntry queue=\">\" maxBrowsePageSize=\"1000\"/>",
                        "application/xml")));

        var seen = io.github.sudoitir.rahdar.platform.broker.BrowseBound.of(page(Optional.of(bound)));

        assertThat(seen.reason()).isEqualTo("The broker returns at most 400 messages of a browse.");
        assertThat(seen.remedy().text()).isEqualTo("Raise maxBrowsePageSize in the destination policy.");
        assertThat(seen.remedy().snippet()).contains("maxBrowsePageSize");
        assertThat(seen.remedy().mediaType()).isEqualTo("application/xml");
    }

    @Test
    void aLimitWithNoRemedyHasNone() {
        var seen = io.github.sudoitir.rahdar.platform.broker.BrowseBound.of(
                page(Optional.of(new BrowseBound("A window.", Optional.empty()))));

        assertThat(seen.reason()).isEqualTo("A window.");
        assertThat(seen.remedy()).isNull();
    }

    @Test
    void aPageTheBrokerDidNotBoundHasNoBound() {
        assertThat(io.github.sudoitir.rahdar.platform.broker.BrowseBound.of(page(Optional.empty())))
                .isNull();
    }
}
