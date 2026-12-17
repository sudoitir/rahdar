package io.github.sudoitir.rahdar.system.activemq;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrowsePage;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance.AcceptanceFacts;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance.AcceptanceFinding;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance.AcceptanceInput;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance.BatchVerdict;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance.FindingKind;
import io.github.sudoitir.rahdar.platform.broker.TransferStaging.TransferSource;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads;
import io.github.sudoitir.rahdar.platform.clusters.NodeLoads.NodeLoad;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** A Classic target is judged from its store and memory load, and a full store makes a run wait, not fail. */
class ActiveMqTransferAcceptanceTest {

    private static final UUID CLUSTER = UUID.fromString("00000000-0000-0000-0000-0000000000a9");
    private static final UUID NODE = UUID.fromString("00000000-0000-0000-0000-0000000000b9");
    private static final TransferSource QUEUE = new TransferSource("orders", "orders", "ANYCAST");
    private static final long MB = 1024L * 1024L;

    private final BrokerMessages messages = Mockito.mock(BrokerMessages.class);
    private final NodeLoads loads = Mockito.mock(NodeLoads.class);
    private final ActiveMqTransferAcceptance acceptance = new ActiveMqTransferAcceptance(messages, loads);

    private static AcceptanceInput input(Long bytes) {
        return new AcceptanceInput(10L, bytes, false, false, true, false, false, 80);
    }

    private ActiveMqTransferAcceptance.Facts facts(
            double storeUsed, double storeLimit, double memUsed, double memLimit) {
        Attributes attributes = Attributes.builder()
                .put(MetricKeys.NODE_STORE_USED, MetricValue.estimate(storeUsed))
                .put(MetricKeys.NODE_STORE_LIMIT, MetricValue.exact(storeLimit))
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.estimate(memUsed))
                .put(MetricKeys.NODE_MEMORY_LIMIT, MetricValue.exact(memLimit))
                .build();
        Mockito.when(loads.latest(CLUSTER)).thenReturn(Map.of(NODE, new NodeLoad(attributes, true, Instant.now())));
        return (ActiveMqTransferAcceptance.Facts) acceptance.read(CLUSTER, NODE, QUEUE);
    }

    private static List<String> codes(List<AcceptanceFinding> findings, FindingKind kind) {
        return findings.stream()
                .filter(f -> f.kind() == kind)
                .map(AcceptanceFinding::code)
                .toList();
    }

    @Test
    void aTargetWithRoomOnlyCarriesTheDuplicateWarning() {
        var target = facts(100 * MB, 1000 * MB, 100 * MB, 1000 * MB);

        List<AcceptanceFinding> findings = acceptance.evaluate(target, input(10 * MB), "orders", "orders");

        assertThat(codes(findings, FindingKind.REFUSE)).isEmpty();
        assertThat(codes(findings, FindingKind.WARN)).containsExactly("duplicates-possible");
        assertThat(codes(findings, FindingKind.UNKNOWN)).isEmpty();
    }

    @Test
    void aFullStoreRefuses() {
        var target = facts(1000 * MB, 1000 * MB, 100 * MB, 1000 * MB);

        assertThat(codes(acceptance.evaluate(target, input(MB), "orders", "orders"), FindingKind.REFUSE))
                .containsExactly("store-full");
    }

    @Test
    void aSelectionLargerThanTheRoomLeftRefuses() {
        var target = facts(900 * MB, 1000 * MB, 100 * MB, 1000 * MB);

        assertThat(codes(acceptance.evaluate(target, input(200 * MB), "orders", "orders"), FindingKind.REFUSE))
                .containsExactly("capacity");
    }

    @Test
    void aStoreNearTheThresholdWarns() {
        var target = facts(790 * MB, 1000 * MB, 100 * MB, 1000 * MB);

        assertThat(codes(acceptance.evaluate(target, input(20 * MB), "orders", "orders"), FindingKind.WARN))
                .contains("store-tight");
    }

    @Test
    void memoryNearTheThresholdWarns() {
        var target = facts(100 * MB, 1000 * MB, 900 * MB, 1000 * MB);

        assertThat(codes(acceptance.evaluate(target, input(MB), "orders", "orders"), FindingKind.WARN))
                .contains("memory-tight");
    }

    @Test
    void aTargetThatReportedNoLoadIsUnknownNeverPassing() {
        var target = (ActiveMqTransferAcceptance.Facts) acceptance.read(CLUSTER, NODE, QUEUE);

        List<AcceptanceFinding> findings = acceptance.evaluate(target, input(MB), "orders", "orders");

        assertThat(codes(findings, FindingKind.UNKNOWN)).containsExactlyInAnyOrder("store-unknown", "memory-unknown");
    }

    @Test
    void aSplitPairAndTheSameQueueRefuse() {
        var target = facts(100 * MB, 1000 * MB, 100 * MB, 1000 * MB);

        AcceptanceInput split = new AcceptanceInput(10L, MB, false, false, true, false, true, 80);
        assertThat(codes(acceptance.evaluate(target, split, "orders", "orders"), FindingKind.REFUSE))
                .containsExactly("target-split-brain");
        AcceptanceInput same = new AcceptanceInput(10L, MB, true, true, true, false, false, 80);
        assertThat(codes(acceptance.evaluate(target, same, "orders", "orders"), FindingKind.REFUSE))
                .containsExactly("same-subscription");
    }

    @Test
    void aStandbyTargetWarnsBecauseTheServingNodeTakesTheMessages() {
        var target = facts(100 * MB, 1000 * MB, 100 * MB, 1000 * MB);
        AcceptanceInput standby = new AcceptanceInput(10L, MB, false, false, false, false, false, 80);

        assertThat(codes(acceptance.evaluate(target, standby, "orders", "orders"), FindingKind.WARN))
                .contains("target-standby");
    }

    @Test
    void aFullStoreMakesABatchWaitAndARoomyOneProceed() {
        BatchVerdict full = acceptance.batch(facts(1000 * MB, 1000 * MB, 1, 10), MB, 80, "orders", "orders");
        assertThat(full.proceed()).isFalse();
        assertThat(full.refusal()).isNull();
        assertThat(full.waitReason()).contains("store").contains("100%");

        BatchVerdict roomy =
                acceptance.batch(facts(100 * MB, 1000 * MB, 100 * MB, 1000 * MB), MB, 80, "orders", "orders");
        assertThat(roomy.proceed()).isTrue();
    }

    @Test
    void aBatchIsNotHeldAgainstTheRunForWhatCannotBeReadNow() {
        Mockito.when(loads.latest(CLUSTER)).thenReturn(Map.of());
        var target = (ActiveMqTransferAcceptance.Facts) acceptance.read(CLUSTER, NODE, QUEUE);

        assertThat(acceptance.batch(target, MB, 80, "orders", "orders").proceed())
                .isTrue();
    }

    @Test
    void theSourceQueueSizeIsTheMeanOfASampleTimesTheDepthAndIsMarkedAnEstimate() {
        BrowsedMessage small = Mockito.mock(BrowsedMessage.class);
        BrowsedMessage large = Mockito.mock(BrowsedMessage.class);
        Mockito.when(small.size()).thenReturn(100L);
        Mockito.when(large.size()).thenReturn(300L);
        Mockito.when(messages.count(CLUSTER, NODE, "orders", null)).thenReturn(1000L);
        Mockito.when(messages.browse(CLUSTER, NODE, "orders", 1, ActiveMqTransferAcceptance.SAMPLE, null))
                .thenReturn(new BrowsePage(List.of(small, large), 1000L));

        var facts = (ActiveMqTransferAcceptance.Facts) acceptance.read(CLUSTER, NODE, QUEUE);

        assertThat(facts.messageCount()).isEqualTo(1000L);
        assertThat(facts.persistentSize()).isEqualTo(200_000L);
        assertThat(facts.persistentSizeIsEstimate()).isTrue();
    }

    @Test
    void anEmptyQueueHasNoSizeToEstimate() {
        Mockito.when(messages.count(CLUSTER, NODE, "orders", null)).thenReturn(0L);

        var facts = (ActiveMqTransferAcceptance.Facts) acceptance.read(CLUSTER, NODE, QUEUE);

        assertThat(facts.persistentSize()).isNull();
        assertThat(facts.persistentSizeIsEstimate()).isFalse();
    }

    @Test
    void theAcceptanceAnswersForClassicAndAFacetOfTheFactsIsFixed() {
        assertThat(acceptance.system()).isEqualTo(ActiveMqModule.SYSTEM);
        var target = facts(100 * MB, 1000 * MB, 100 * MB, 1000 * MB);
        assertThat(target.filterCountLimit()).isEqualTo(ActiveMqTransferAcceptance.FILTER_COUNT_LIMIT);
    }

    @Test
    void aDepthThatCannotBeReadIsUnknownAndNeverGuessed() {
        Mockito.when(messages.count(CLUSTER, NODE, "orders", null)).thenThrow(new IllegalStateException("down"));

        var facts = (ActiveMqTransferAcceptance.Facts) acceptance.read(CLUSTER, NODE, QUEUE);

        assertThat(facts.messageCount()).isNull();
        assertThat(facts.persistentSize()).isNull();
        assertThat(facts.persistentSizeIsEstimate()).isFalse();
    }

    @Test
    void aSampleThatIsEmptyOrCannotBeBrowsedGivesNoSizeEstimate() {
        Mockito.when(messages.count(CLUSTER, NODE, "orders", null)).thenReturn(50L);
        Mockito.when(messages.browse(CLUSTER, NODE, "orders", 1, ActiveMqTransferAcceptance.SAMPLE, null))
                .thenReturn(new BrowsePage(List.of(), 50L));
        var empty = (ActiveMqTransferAcceptance.Facts) acceptance.read(CLUSTER, NODE, QUEUE);
        assertThat(empty.messageCount()).isEqualTo(50L);
        assertThat(empty.persistentSize()).isNull();

        Mockito.when(messages.browse(CLUSTER, NODE, "orders", 1, ActiveMqTransferAcceptance.SAMPLE, null))
                .thenThrow(new IllegalStateException("browse failed"));
        var failed = (ActiveMqTransferAcceptance.Facts) acceptance.read(CLUSTER, NODE, QUEUE);
        assertThat(failed.messageCount()).isEqualTo(50L);
        assertThat(failed.persistentSize()).isNull();
    }

    @Test
    void factsOfAnotherKindAreUnknownLoad() {
        var other = Mockito.mock(AcceptanceFacts.class);

        assertThat(codes(acceptance.evaluate(other, input(MB), "orders", "orders"), FindingKind.UNKNOWN))
                .containsExactly("load-unknown");
    }

    @Test
    void aStoreWithNoLimitIsUnknownAndNoFractionIsMadeOfAZeroLimit() {
        var noLimit = new ActiveMqTransferAcceptance.Facts(
                1L, null, Optional.of(5.0), Optional.of(0.0), Optional.empty(), Optional.empty());

        assertThat(ActiveMqTransferAcceptance.Facts.fraction(Optional.of(5.0), Optional.of(0.0)))
                .isEmpty();
        assertThat(ActiveMqTransferAcceptance.Facts.fraction(Optional.of(5.0), Optional.of(10.0)))
                .contains(0.5);
        assertThat(codes(acceptance.evaluate(noLimit, input(MB), "orders", "orders"), FindingKind.UNKNOWN))
                .contains("store-unknown", "memory-unknown");
    }

    @Test
    void aSelectionThatFitsButPushesTheStorePastTheThresholdWarns() {
        var target = facts(700 * MB, 1000 * MB, 100 * MB, 1000 * MB);

        List<AcceptanceFinding> findings = acceptance.evaluate(target, input(150 * MB), "orders", "orders");

        assertThat(codes(findings, FindingKind.REFUSE)).isEmpty();
        assertThat(codes(findings, FindingKind.WARN)).contains("store-tight");
    }

    @Test
    void aSelectionOfUnknownSizeLeavesTheStoreRoomUnknown() {
        var target = facts(100 * MB, 1000 * MB, 100 * MB, 1000 * MB);

        assertThat(codes(acceptance.evaluate(target, input(null), "orders", "orders"), FindingKind.UNKNOWN))
                .containsExactly("capacity-unknown");
    }

    @Test
    void aBatchThatWouldPushTheStorePastTheThresholdMakesTheRunWait() {
        BatchVerdict verdict =
                acceptance.batch(facts(700 * MB, 1000 * MB, 100 * MB, 1000 * MB), 150 * MB, 80, "orders", "orders");

        assertThat(verdict.proceed()).isFalse();
        assertThat(verdict.waitReason()).contains("store").contains("80%");
    }

    @Test
    void aBatchWaitsWhileTheMemoryIsAtTheThreshold() {
        BatchVerdict verdict =
                acceptance.batch(facts(100 * MB, 1000 * MB, 900 * MB, 1000 * MB), MB, 80, "orders", "orders");

        assertThat(verdict.proceed()).isFalse();
        assertThat(verdict.refusal()).isNull();
        assertThat(verdict.waitReason()).contains("memory").contains("90%");
    }

    @Test
    void aBatchProceedsOnFactsOfAnotherKind() {
        var other = Mockito.mock(AcceptanceFacts.class);

        assertThat(acceptance.batch(other, MB, 80, "orders", "orders").proceed())
                .isTrue();
    }
}
