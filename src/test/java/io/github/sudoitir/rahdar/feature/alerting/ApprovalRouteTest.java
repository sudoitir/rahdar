package io.github.sudoitir.rahdar.feature.alerting;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.alerting.ApprovalRoute.Facts;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import io.github.sudoitir.rahdar.kernel.gate.HeldRequestChanged;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ApprovalRouteTest {

    private static final String PLUGIN = "acme-approvals";
    private static final UUID PROD = UUID.randomUUID();
    private static final UUID CLUSTER = UUID.randomUUID();

    private static Facts facts(
            List<UUID> environments, List<UUID> clusters, String standsAsideFor, boolean handedOver) {
        return new Facts(
                List.of(ApprovalNoticeEvent.REQUESTED),
                ApprovalNoticeContent.SUMMARY,
                environments,
                clusters,
                standsAsideFor,
                handedOver,
                false);
    }

    private static boolean silent(Facts facts, String deciding, String heldBy) {
        return new ApprovalRoute(UUID.randomUUID(), facts, Instant.EPOCH, "ops")
                .silent(
                        deciding,
                        new HeldRequestChanged(
                                UUID.randomUUID(),
                                HeldEvent.Kind.REQUESTED,
                                heldBy,
                                "Purge",
                                "alice",
                                OperationScope.GLOBAL,
                                List.of(),
                                Instant.EPOCH,
                                "/operations/1"));
    }

    @Test
    void aRouteWithoutLimitsCoversEverythingAndBothLimitsHaveToMatch() {
        UUID other = UUID.randomUUID();

        assertThat(facts(null, null, null, false).covers(CLUSTER, null)).isTrue();
        assertThat(facts(List.of(PROD), null, null, false).covers(CLUSTER, PROD))
                .isTrue();
        assertThat(facts(List.of(PROD), null, null, false).covers(CLUSTER, null))
                .isFalse();
        assertThat(facts(List.of(PROD), null, null, false).covers(CLUSTER, other))
                .isFalse();
        assertThat(facts(List.of(PROD), List.of(CLUSTER), null, false).covers(CLUSTER, PROD))
                .isTrue();
        assertThat(facts(List.of(PROD), List.of(CLUSTER), null, false).covers(other, PROD))
                .isFalse();
    }

    @Test
    void itIsSilentOnlyAboutWhatThePluginThatDecidesHeld() {
        Facts aside = facts(null, null, PLUGIN, false);

        assertThat(silent(aside, PLUGIN, PLUGIN)).isTrue();
        assertThat(silent(aside, PLUGIN, BuiltInApprovalProvider.ID)).isFalse();
        assertThat(silent(aside, null, PLUGIN)).as("the plugin is gone").isFalse();
        assertThat(silent(aside, "other-approvals", PLUGIN)).isFalse();
        assertThat(silent(facts(null, null, null, false), PLUGIN, PLUGIN)).isFalse();
    }

    @Test
    void whatWasHandedOverSaysNothingBeforeTheSwitch() {
        Facts waiting = facts(null, null, PLUGIN, true);

        assertThat(silent(waiting, PLUGIN, BuiltInApprovalProvider.ID)).isTrue();
        assertThat(silent(waiting, null, PLUGIN)).isFalse();
        assertThat(silent(waiting.settledAs(true), PLUGIN, BuiltInApprovalProvider.ID))
                .as("it has started once, and the plugin tells only about its own")
                .isFalse();
    }

    @Test
    void theOrderAndRepetitionOfWhatIsChosenDoNotMatter() {
        assertThat(new Facts(
                                List.of(
                                        ApprovalNoticeEvent.FAILED,
                                        ApprovalNoticeEvent.REQUESTED,
                                        ApprovalNoticeEvent.REQUESTED),
                                ApprovalNoticeContent.SUMMARY,
                                null,
                                null,
                                null,
                                false,
                                false)
                        .events())
                .containsExactly(ApprovalNoticeEvent.REQUESTED, ApprovalNoticeEvent.FAILED);
    }

    @Test
    void tellingLessIsSilencingAndTellingMoreIsNot() {
        Facts all = facts(null, null, null, false);
        Facts limited = facts(null, List.of(CLUSTER), null, false);

        assertThat(ApprovalRouteRules.silences(all, limited)).isTrue();
        assertThat(ApprovalRouteRules.silences(limited, all)).isFalse();
        assertThat(ApprovalRouteRules.silences(all, facts(null, null, PLUGIN, false)))
                .isTrue();
        assertThat(ApprovalRouteRules.silences(all, null)).isTrue();
        assertThat(ApprovalRouteRules.silences(null, all)).isFalse();
    }

    @Test
    void everyEventHasItsKindAndNobodyIsToldAboutTheOthers() {
        assertThat(ApprovalNoticeEvent.values())
                .allSatisfy(event ->
                        assertThat(ApprovalNoticeEvent.of(event.kind())).contains(event));
        Set<HeldEvent.Kind> untold = EnumSet.allOf(HeldEvent.Kind.class);
        untold.removeIf(kind -> ApprovalNoticeEvent.of(kind).isPresent());
        assertThat(untold).containsExactlyInAnyOrder(HeldEvent.Kind.VOTE_REFUSED, HeldEvent.Kind.EXECUTING);
    }
}
