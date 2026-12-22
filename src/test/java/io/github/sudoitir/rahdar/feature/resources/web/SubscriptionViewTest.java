package io.github.sudoitir.rahdar.feature.resources.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.Backlog;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.SubscriptionView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The subscription view says whether it is a dead-letter queue, and keeps "not known" apart from "no". */
class SubscriptionViewTest {

    private static SubscriptionView view() {
        return new SubscriptionView(
                "artemis.queue/DLQ",
                "artemis.queue",
                new KindName("Subscription", "Subscriptions"),
                "DLQ",
                null,
                Map.of(),
                true,
                Backlog.exact(2),
                0,
                0,
                0,
                1,
                1,
                false,
                false,
                List.of(),
                List.of(),
                null,
                null,
                null);
    }

    @Test
    void deadLetterIsUnknownUntilTheAccessStepSetsIt() {
        assertThat(view().deadLetter()).isNull();
    }

    @Test
    void withAccessCarriesTheDeadLetterAnswer() {
        assertThat(view().withAccess(List.of(), null, true).deadLetter()).isTrue();
        assertThat(view().withAccess(List.of(), null, false).deadLetter()).isFalse();
        assertThat(view().withAccess(List.of(), null, null).deadLetter()).isNull();
    }
}
