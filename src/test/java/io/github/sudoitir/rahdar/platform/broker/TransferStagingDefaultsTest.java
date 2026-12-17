package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import io.github.sudoitir.rahdar.platform.broker.TransferStaging.TransferSource;
import java.time.Instant;
import java.util.OptionalLong;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A system that can always count and move a bounded batch needs say nothing more: the defaults are its answers. */
class TransferStagingDefaultsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final UUID NODE = UUID.randomUUID();
    private static final TransferSource SOURCE = new TransferSource("orders", "orders", "ANYCAST");
    private static final Instant T0 = Instant.parse("2026-12-16T12:00:00Z");

    private final TransferStaging staging = mock(TransferStaging.class, CALLS_REAL_METHODS);

    @Test
    void aMoveIsBoundedByCountUnlessTheSystemSaysItCannotBe() {
        assertThat(staging.movesWholeSelection()).isFalse();
    }

    @Test
    void whatRemainsIsTheCountOfTheSelection() {
        doReturn(4L).when(staging).countSelected(CLUSTER, NODE, SOURCE, "a = 1", T0);

        assertThat(staging.remainingSelected(CLUSTER, NODE, SOURCE, "a = 1", T0))
                .isEqualTo(OptionalLong.of(4));
    }

    @Test
    void nothingMatchingIsAnExactZeroAndTheDefaultReasonSaysTheSourceCouldNotSay() {
        doReturn(0L).when(staging).countSelected(CLUSTER, NODE, SOURCE, "a = 1", T0);

        assertThat(staging.remainingSelected(CLUSTER, NODE, SOURCE, "a = 1", T0))
                .hasValue(0);
        assertThat(staging.unknownRemainderReason()).contains("could not say how many");
    }
}
