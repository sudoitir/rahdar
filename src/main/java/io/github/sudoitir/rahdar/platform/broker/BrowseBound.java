package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.openbroker.messaging.BrowsePage;

/**
 * Why the broker ended a browse page before the queue's end, for a limit of its own such as a browse window.
 *
 * @param reason the limit in words: what ended the page and how far it reached
 * @param remedy the broker change that widens it, or null when there is none
 */
public record BrowseBound(String reason, Remedy remedy) {

    /**
     * How to widen the limit.
     *
     * @param text what to change
     * @param snippet the setting to copy, or null
     * @param mediaType the snippet's media type, such as application/xml, or null
     */
    public record Remedy(String text, String snippet, String mediaType) {}

    /** The bound the broker put on the SDK's page, or null when it put none. */
    static BrowseBound of(BrowsePage page) {
        return page.bound()
                .map(bound -> new BrowseBound(
                        bound.reason(),
                        bound.remedy()
                                .map(r -> new Remedy(r.text(), r.snippet(), r.mediaType()))
                                .orElse(null)))
                .orElse(null);
    }
}
