package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.messaging.BrowsePage;

/**
 * Why the broker ended a browse page before the queue's end, for a limit of its own such as a browse window.
 *
 * @param reason the limit in words: what ended the page and how far it reached
 * @param remedy the broker setting that widens it, or null when there is none
 */
public record BrowseBound(String reason, String remedy) {

    /** The bound the broker put on the SDK's page, or null when it put none. */
    static BrowseBound of(BrowsePage page) {
        return page.bound()
                .map(bound -> new BrowseBound(
                        bound.reason(), bound.remedy().map(r -> r.text()).orElse(null)))
                .orElse(null);
    }
}
