package io.github.sudoitir.rahdar.feature.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.FindingKind;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance.AcceptanceFacts;
import org.junit.jupiter.api.Test;

/** A size the source could only estimate is projected for the capacity check and said to be an estimate. */
class TransferSizeEstimateTest {

    private record Source(Long messageCount, Long persistentSize, boolean estimate) implements AcceptanceFacts {

        @Override
        public int filterCountLimit() {
            return 400;
        }

        @Override
        public boolean persistentSizeIsEstimate() {
            return estimate;
        }
    }

    @Test
    void anEstimatedSourceSizeIsProjectedAndSaidToBeAnEstimate() {
        Source source = new Source(1000L, 200_000L, true);

        Long bytes = TransferService.projectedBytes(10L, source);

        assertThat(bytes).isEqualTo(2_000L);
        assertThat(TransferService.sizeEstimateFinding(bytes, source)).hasValueSatisfying(finding -> {
            assertThat(finding.kind()).isEqualTo(FindingKind.UNKNOWN);
            assertThat(finding.code()).isEqualTo("size-estimate");
            assertThat(finding.words()).contains("estimate");
        });
    }

    @Test
    void aSizeTheBrokerReportedItselfIsNotCalledAnEstimate() {
        Source source = new Source(1000L, 200_000L, false);

        assertThat(TransferService.sizeEstimateFinding(2_000L, source)).isEmpty();
    }

    @Test
    void noSizeHasNothingToSay() {
        assertThat(TransferService.sizeEstimateFinding(null, new Source(1000L, null, true)))
                .isEmpty();
    }
}
