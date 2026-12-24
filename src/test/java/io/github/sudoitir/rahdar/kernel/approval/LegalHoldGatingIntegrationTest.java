package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.audit.AuditHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditFeedPermissions;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHolds;
import io.github.sudoitir.rahdar.kernel.gate.HeldOperationView;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A legal hold is placed at once, and ends only when a second person approves its release (ADR-0305). */
class LegalHoldGatingIntegrationTest extends GatedAccessTestBase {

    private static final String TYPE = "legal-hold.release";
    private static final AuditHold RECORDS =
            new AuditHold(null, null, null, null, "LEGAL_HOLD_GATING_TEST", null, null);

    @Autowired
    LegalHolds holds;

    private Person alice;
    private Person bob;

    @BeforeEach
    void people() {
        clear();
        jdbc.update("UPDATE rahdar_replica SET state = 'stopped', stopped_at = now()"
                + " WHERE NOT ('legal-holds' = ANY (capabilities))");
        alice = newUser(AuditFeedPermissions.HOLD);
        bob = approver();
        approversAre(bob);
        arm();
        signIn(alice);
    }

    @AfterEach
    void clear() {
        jdbc.execute("TRUNCATE audit_legal_hold_release, audit_legal_hold");
    }

    private boolean active(LegalHold hold) {
        signIn(alice);
        return holds.get(hold.id()).active();
    }

    @Test
    void placingIsNeverHeldAndAReleaseWaitsForASecondPerson() {
        LegalHold hold = holds.place("Case 7", RECORDS);
        assertThat(hold.active()).isTrue();

        UUID id = hold(alice, () -> holds.release(hold.id(), "Case closed"));

        assertThat(active(hold)).as("nothing ends while the release waits").isTrue();
        assertThat(holds.pendingReleases())
                .as("whoever reads the holds sees that this one is about to end")
                .extracting(HeldOperationView::id)
                .containsExactly(id);
        assertTraits(TYPE, Trait.DESTRUCTIVE, Trait.GATE_INTEGRITY);
        signIn(bob);
        assertThat(approvals.get(id).view().summary())
                .contains(alice.username())
                .doesNotContain("Case");
        assertThat(approvals.get(id).view().display())
                .as("who approves reads why it was placed and why it ends")
                .extracting(row -> row.to())
                .contains("Case 7", "Case closed");

        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);

        assertThat(active(hold)).isFalse();
        assertThat(holds.get(hold.id()).release().releasedByUsername()).isEqualTo(alice.username());
    }

    @Test
    void aReleaseOfAHoldThatWasReleasedInTheMeantimeIsRefused() {
        LegalHold hold = holds.place("Case 7", RECORDS);
        UUID first = hold(alice, () -> holds.release(hold.id(), "Case closed"));
        UUID second = hold(alice, () -> holds.release(hold.id(), "Case closed, again"));
        approve(bob, first);
        awaitState(first, HeldState.SUCCEEDED);

        approve(bob, second);

        awaitState(second, HeldState.REFUSED);
        signIn(alice);
        assertThat(holds.get(hold.id()).release().reason()).isEqualTo("Case closed");
    }
}
