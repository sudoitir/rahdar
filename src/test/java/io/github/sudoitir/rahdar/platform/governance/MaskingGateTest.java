package io.github.sudoitir.rahdar.platform.governance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.approval.OperationTypes;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.governance.FindingsService.MaskingFindingParams;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService.MaskingRuleCreateParams;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService.MaskingRuleDeleteParams;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService.MaskingRuleUpdateParams;
import io.github.sudoitir.rahdar.platform.governance.web.GovernanceRuleViews.RuleRequest;
import io.github.sudoitir.rahdar.support.GateProbe;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.RowRace;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The changes to what is masked in messages, through the real gate: what can expose data says so. */
class MaskingGateTest extends PostgresIntegrationTest {

    private static final String READ = GovernancePermissions.GOVERNANCE_READ;

    private final String destination = "masking." + UUID.randomUUID();

    @Autowired
    GovernanceRuleService rules;

    @Autowired
    FindingsService findings;

    @Autowired
    OperationTypes types;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    private GateProbe probe;

    @BeforeEach
    void signIn() {
        jdbc.update("UPDATE plugin_install SET approval_provider = false");
        probe = new GateProbe(jdbc);
        probe.signIn(READ, GovernancePermissions.GOVERNANCE_WRITE);
    }

    @AfterEach
    void cleanUp() {
        SecurityContextHolder.clearContext();
        jdbc.update("DELETE FROM classification_finding WHERE destination = ?", destination);
        jdbc.update("DELETE FROM governance_rule WHERE destination_pattern = ?", destination);
        jdbc.update("DELETE FROM audit_event WHERE target_type IN ('GOVERNANCE_RULE', 'CLASSIFICATION_FINDING')");
    }

    private RuleRequest rule(String action, boolean enabled) {
        return new RuleRequest(destination, "PROPERTY", "customerName", "PERSONAL", action, enabled);
    }

    private UUID created() {
        return rules.create(rule(null, true)).id();
    }

    private UUID finding() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO classification_finding
                    (first_seen_at, last_seen_at, hit_count, destination, location, field_path, data_class, id)
                VALUES (now(), now(), 1, ?, 'PROPERTY', 'contact', 'EMAIL', ?)
                """, destination, id);
        return id;
    }

    private List<String> audited(String targetType) {
        return jdbc.queryForList(
                "SELECT action || ' ' || outcome FROM audit_event WHERE target_type = ? ORDER BY id",
                String.class,
                targetType);
    }

    private boolean stands(UUID ruleId) {
        return rules.list().stream().anyMatch(r -> r.id().equals(ruleId));
    }

    @Test
    void eachChangeIsOneOperationThatSucceeded() {
        UUID id = created();
        rules.update(id, rule(null, false));
        rules.delete(id);
        findings.confirm(finding());

        assertThat(probe.recorded())
                .containsExactly(
                        "masking-rule.create SUCCEEDED",
                        "masking-rule.update SUCCEEDED",
                        "masking-rule.delete SUCCEEDED",
                        "masking-finding.decide SUCCEEDED");
        assertThat(audited("GOVERNANCE_RULE"))
                .containsExactly(
                        "CREATE_GOVERNANCE_RULE SUCCESS",
                        "DISABLE_GOVERNANCE_RULE SUCCESS",
                        "DELETE_GOVERNANCE_RULE SUCCESS");
        assertThat(audited("CLASSIFICATION_FINDING")).containsExactly("CONFIRM_FINDING SUCCESS");
    }

    @Test
    void whoMayOnlyReadIsRefusedBeforeTheGateAndByEachEstimateAndReplay() {
        UUID id = created();
        MaskingRuleCreateParams create = rules.planCreate(rule(null, true));
        MaskingRuleUpdateParams update = rules.planUpdate(id, rule(null, false));
        MaskingRuleDeleteParams delete = rules.planDelete(id);
        MaskingFindingParams decide = findings.planDecision(finding(), true);
        probe.signIn(READ);

        assertThatThrownBy(() -> rules.delete(id)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> rules.stateNow(create)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> rules.stateNow(update)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> rules.stateNow(delete)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> findings.stateNow(decide)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> rules.replay(create)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> rules.replay(update)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> rules.replay(delete)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> findings.replay(decide)).isInstanceOf(AccessDeniedException.class);
        assertThat(probe.recorded()).containsExactly("masking-rule.create SUCCEEDED");
    }

    @Test
    void aRequestAgainstARuleChangedSinceIsRefusedAndRecordedAsFailed() {
        UUID id = created();
        MaskingRuleDeleteParams asked = rules.planDelete(id);
        String before = rules.stateNow(asked);
        rules.update(id, rule("DROP", true));

        assertThat(rules.stateNow(asked)).isNotEqualTo(before);
        assertThatThrownBy(() -> rules.replay(asked)).isInstanceOf(StalePreviewException.class);

        assertThat(stands(id)).isTrue();
        assertThat(probe.recorded().getLast()).isEqualTo("masking-rule.delete FAILED");
        assertThat(audited("GOVERNANCE_RULE").getLast()).isEqualTo("DELETE_GOVERNANCE_RULE FAILURE");
    }

    @Test
    void aRuleThatOnlyExposesDataSinceTheRequestIsRefused() {
        MaskingRuleCreateParams asked = rules.planCreate(rule("PARTIAL", true));
        assertThat(asked.exposure().rules()).isZero();
        String before = rules.stateNow(asked);
        rules.create(rule("DROP", true));

        assertThat(rules.stateNow(asked)).isNotEqualTo(before);
        assertThatThrownBy(() -> rules.replay(asked)).isInstanceOf(StalePreviewException.class);
    }

    @Test
    void aFindingDecidedSinceIsNotDecidedAgain() {
        UUID id = finding();
        MaskingFindingParams asked = findings.planDecision(id, true);
        String before = findings.stateNow(asked);
        findings.dismiss(id);

        assertThat(findings.stateNow(asked)).isNotEqualTo(before);
        assertThatThrownBy(() -> findings.replay(asked)).isInstanceOf(ConflictException.class);
        assertThat(probe.recorded())
                .containsExactly("masking-finding.decide SUCCEEDED", "masking-finding.decide FAILED");
    }

    @Test
    void whatExposesDataSaysSoToTheApproverAndToThePolicies() {
        Map<String, Object> create = Map.of(
                "destinationPattern", destination,
                "target", "PROPERTY",
                "selector", "customerName",
                "dataClass", "PERSONAL");
        OperationTypes.Plan adding = types.preview("masking-rule.create", create);
        assertThat(adding.traits()).containsExactlyInAnyOrder(Trait.SETTINGS, Trait.ACCESS_CONTROL);
        assertThat(adding.display()).contains(new DisplayRow("Automatic detection in this field", "on", "off"));
        assertThat(adding.effect().detail()).contains("Automatic detection stops");
        OperationTypes.Plan credential = types.preview(
                "masking-rule.create",
                Map.of("target", "PROPERTY", "selector", "sessionKey", "dataClass", "CREDENTIAL"));
        assertThat(credential.traits()).containsExactly(Trait.SETTINGS);
        assertThat(credential.summary()).doesNotContain("expose");
        types.run("masking-rule.create", create, adding.etag());
        UUID id = rules.list().stream()
                .filter(r -> destination.equals(r.destinationPattern()))
                .findFirst()
                .orElseThrow()
                .id();

        OperationTypes.Plan off = types.preview(
                "masking-rule.update",
                Map.of(
                        "ruleId",
                        id.toString(),
                        "destinationPattern",
                        destination,
                        "target",
                        "PROPERTY",
                        "selector",
                        "customerName",
                        "dataClass",
                        "PERSONAL",
                        "enabled",
                        false));
        assertThat(off.traits()).containsExactlyInAnyOrder(Trait.SETTINGS, Trait.ACCESS_CONTROL);
        assertThat(off.summary()).startsWith("Turn off the masking rule").endsWith("can expose data masked today");
        assertThat(off.display())
                .contains(new DisplayRow("Rule", "on", "off"))
                .extracting(DisplayRow::label)
                .contains("Exposes data")
                .doesNotContain("Destinations", "Field", "Data", "Values");

        OperationTypes.Plan gone = types.preview("masking-rule.delete", Map.of("ruleId", id.toString()));
        assertThat(gone.traits()).containsExactlyInAnyOrder(Trait.SETTINGS, Trait.ACCESS_CONTROL, Trait.DESTRUCTIVE);

        String findingId = finding().toString();
        OperationTypes.Plan dismiss =
                types.preview("masking-finding.decide", Map.of("findingId", findingId, "decision", "DISMISS"));
        assertThat(dismiss.traits()).contains(Trait.ACCESS_CONTROL);
        assertThat(dismiss.summary()).startsWith("Leave email in property contact");
        assertThat(types.preview("masking-finding.decide", Map.of("findingId", findingId, "decision", "CONFIRM"))
                        .display())
                .contains(new DisplayRow("Automatic detection in this field", "on", "off"));
    }

    @Test
    void anInvalidRuleIsRefusedByItsTypeAsByItsEndpoint() {
        Map<String, Object> spaces = Map.of(
                "destinationPattern", "has space",
                "target", "PROPERTY",
                "selector", "a",
                "dataClass", "PERSONAL");

        assertThatThrownBy(() -> types.preview("masking-rule.create", spaces))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("destinationPattern: must not contain spaces");
    }

    @Test
    void anApprovalDoesNotCoverAnExposureThatAppearedWhileItWaited() {
        rules.create(new RuleRequest(destination, "PROPERTY", "*Name", "CREDENTIAL", null, true));
        MaskingRuleUpdateParams asked = rules.planUpdate(
                rules.create(new RuleRequest(destination, "PROPERTY", "customer*", "CREDENTIAL", null, true))
                        .id(),
                rule("PARTIAL", true));
        assertThat(asked.exposure().any()).isTrue();
        String before = rules.stateNow(asked);
        rules.create(new RuleRequest(destination, "PROPERTY", "*erName", "CREDENTIAL", null, true));

        assertThat(rules.stateNow(asked)).isNotEqualTo(before);
        assertThatThrownBy(() -> rules.replay(asked)).isInstanceOf(StalePreviewException.class);
    }

    @Test
    void ofTwoEditsAtTheSameMomentTheLaterIsRefused() {
        UUID id = created();

        Throwable later = RowRace.against(
                transactions,
                jdbc,
                () -> {
                    jdbc.update("UPDATE governance_policy SET version = version + 1 WHERE id = 1");
                    jdbc.update("UPDATE governance_rule SET action = 'DROP' WHERE id = ?", id);
                },
                () -> rules.update(id, rule("PARTIAL", true)));

        assertThat(later).isInstanceOf(StalePreviewException.class);
        assertThat(jdbc.queryForObject("SELECT action FROM governance_rule WHERE id = ?", String.class, id))
                .isEqualTo("DROP");
    }

    @Test
    void aFindingIsNotConfirmedAgainstRulesAnotherChangeIsWriting() {
        UUID id = finding();

        Throwable later = RowRace.against(
                transactions,
                jdbc,
                () -> {
                    jdbc.update("UPDATE governance_policy SET version = version + 1 WHERE id = 1");
                    jdbc.update("""
                            INSERT INTO governance_rule
                                (created_at, updated_at, destination_pattern, target, selector, data_class, enabled)
                            VALUES (now(), now(), ?, 'PROPERTY', 'cont*', 'CREDENTIAL', true)
                            """, destination);
                },
                () -> findings.dismiss(id));

        assertThat(later).isInstanceOf(StalePreviewException.class);
    }

    @Test
    void aHeldChangeToANameInAnotherUnicodeFormRunsAndKeepsTheName() {
        String decomposed = "cafe\u0301";
        UUID id = rules.create(new RuleRequest(destination, "PROPERTY", decomposed, "PERSONAL", null, true))
                .id();
        MaskingRuleUpdateParams asked =
                rules.planUpdate(id, new RuleRequest(destination, "PROPERTY", decomposed, "PERSONAL", null, false));
        MaskingRuleUpdateParams held =
                JsonMapper.builder().build().readValue(CanonicalJson.write(asked), MaskingRuleUpdateParams.class);

        assertThat(rules.stateNow(held)).isEqualTo(rules.stateNow(asked));
        rules.replay(held);

        assertThat(rules.list())
                .filteredOn(r -> r.id().equals(id))
                .singleElement()
                .satisfies(r -> {
                    assertThat(r.enabled()).isFalse();
                    assertThat(r.selector()).isEqualTo(decomposed);
                });
    }
}
