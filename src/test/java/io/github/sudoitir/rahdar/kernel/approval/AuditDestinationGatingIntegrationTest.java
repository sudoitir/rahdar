package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinationKind;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinationSettings;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations;
import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations.Request;
import io.github.sudoitir.rahdar.feature.auditexport.AuditExportPermissions;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GateRequest;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.support.AuditChainFixture;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Where the audit trail goes changes only when a second person approves it, who sees where and never a secret (ADR-0307). */
class AuditDestinationGatingIntegrationTest extends GatedAccessTestBase {

    private static final String KEY = "signing-key-nobody-sees";
    private static final String PATH = "path-token-nobody-sees";

    @Autowired
    AuditDestinations destinations;

    @Autowired
    LockProvider locks;

    private AuditChainFixture fixture;
    private Person alice;
    private Person bob;

    @BeforeEach
    void people() {
        fixture = new AuditChainFixture(jdbc, locks);
        alice = newUser(AuditExportPermissions.FORWARD);
        bob = approver();
        approversAre(bob);
        arm();
        signIn(alice);
    }

    @AfterEach
    void clear() {
        fixture.close();
        jdbc.update("DELETE FROM audit_event WHERE target_type = 'AUDIT_DESTINATION'");
    }

    /** It is never on, so nothing is sent. */
    private static Request webhook(String host, String key) {
        return new Request(
                "hook",
                AuditDestinationKind.WEBHOOK,
                false,
                new AuditDestinationSettings(
                        null, null, null, null, null, "https://" + host + "/" + PATH, null, null, null, null),
                key == null ? null : Map.of("signingKey", key));
    }

    private void assertNothingSecret(String type) {
        GateRequest shown = lastRequest(type);
        assertThat(shown.params() + shown.display() + shown.summary() + shown.effect())
                .doesNotContain(KEY, PATH);
    }

    private UUID added() {
        UUID held = hold(alice, () -> destinations.create(webhook("10.1.2.3", KEY)));
        approve(bob, held);
        awaitState(held, HeldState.SUCCEEDED);
        signIn(alice);
        return destinations.list().getFirst().destination().id();
    }

    @Test
    void addingOneIsHeldAndTheApproverSeesWhereItGoesAndThatTheChainIsTurnedOn() {
        UUID held = hold(alice, () -> destinations.create(webhook("10.1.2.3", KEY)));

        assertThat(destinations.list()).isEmpty();
        assertTraits("audit-destination.create", Trait.SETTINGS, Trait.ACCESS_CONTROL);
        assertThat(lastRequest("audit-destination.create").display())
                .contains(
                        DisplayRow.of("Path of the address", "set anew, not shown"),
                        DisplayRow.of("Address", "10.1.2.3:443"),
                        new DisplayRow("Audit chain", "off", "on"));
        assertNothingSecret("audit-destination.create");
        approve(bob, held);
        awaitState(held, HeldState.SUCCEEDED);
        signIn(alice);
        assertThat(destinations.list())
                .singleElement()
                .satisfies(s -> assertThat(s.destination().secretNames()).containsExactly("signingKey", "urlPath"));
    }

    @Test
    void changingAndDeletingOneNeedASecondPersonUnderAnyPolicy() {
        UUID id = added();

        UUID update = hold(alice, () -> destinations.update(id, webhook("10.1.2.4", KEY)));
        assertTraits("audit-destination.update", Trait.SETTINGS, Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
        assertThat(lastRequest("audit-destination.update").display())
                .contains(new DisplayRow("Address", "10.1.2.3:443", "10.1.2.4:443"));
        assertNothingSecret("audit-destination.update");
        approve(bob, update);
        awaitState(update, HeldState.SUCCEEDED);

        UUID delete = hold(alice, () -> destinations.delete(id));
        assertTraits("audit-destination.delete", Trait.SETTINGS, Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
        assertNothingSecret("audit-destination.delete");
        approve(bob, delete);
        awaitState(delete, HeldState.SUCCEEDED);
        signIn(alice);
        assertThat(destinations.list()).isEmpty();
    }

    /** Gives it three entries, and says when the first was written. */
    private Instant delivered(UUID id) {
        jdbc.update("INSERT INTO audit_chain_entry (seq, kind, ts, prev_hash, hash, body)"
                + " SELECT n, 'ANCHOR', now(), '', '', '' FROM generate_series(1000001, 1000003) n");
        jdbc.update("UPDATE audit_destination SET cursor_seq = 1000003 WHERE id = ?", id);
        return jdbc.queryForObject("SELECT ts FROM audit_chain_entry WHERE seq = 1000001", Timestamp.class)
                .toInstant();
    }

    @Test
    void olderRecordsAreNotSentToAnAddressThatNobodyApproved() {
        UUID id = added();
        Instant from = delivered(id);
        UUID held = hold(alice, () -> destinations.resend(id, from));
        assertThat(lastRequest("audit-destination.resend").display())
                .contains(DisplayRow.of("Address", "10.1.2.3:443"));
        assertNothingSecret("audit-destination.resend");
        jdbc.update(
                "UPDATE audit_destination SET settings = jsonb_set(settings, '{url}', '\"https://10.1.2.4\"') WHERE id = ?",
                id);

        approve(bob, held);

        awaitState(held, HeldState.REFUSED);
        signIn(alice);
        assertThat(destinations.get(id).destination().cursor()).isEqualTo(1000003);
    }

    @Test
    void sendingAgainNeedsASecondPersonBecauseNewRecordsWaitForIt() {
        UUID id = added();
        Instant from = delivered(id);

        UUID held = hold(alice, () -> destinations.resend(id, from));

        assertTraits("audit-destination.resend", Trait.ACCESS_CONTROL, Trait.GATE_INTEGRITY);
        assertThat(lastRequest("audit-destination.resend").effect().count()).isEqualTo(3);
        assertThat(destinations.get(id).destination().cursor()).isEqualTo(1000003);
        approve(bob, held);
        awaitState(held, HeldState.SUCCEEDED);
        signIn(alice);
        assertThat(destinations.get(id).destination().cursor()).isEqualTo(1000000);
    }

    @Test
    void aRequestAgainstWhatHasChangedSinceIsRefused() {
        UUID id = added();
        UUID update = hold(alice, () -> destinations.update(id, webhook("10.1.2.4", KEY)));
        jdbc.update("UPDATE audit_destination SET name = 'renamed' WHERE id = ?", id);

        approve(bob, update);

        awaitState(update, HeldState.REFUSED);
        signIn(alice);
        assertThat(destinations.get(id).destination().settings().url()).contains("10.1.2.3");
    }
}
