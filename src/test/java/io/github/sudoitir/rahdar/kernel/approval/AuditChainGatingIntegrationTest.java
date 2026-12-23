package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.auditexport.AuditChain;
import io.github.sudoitir.rahdar.feature.auditexport.AuditExportPermissions;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.support.AuditChainFixture;
import java.util.UUID;
import net.javacrumbs.shedlock.core.LockProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The audit chain is turned on at once, and off only when a second person approves it (ADR-0306). */
class AuditChainGatingIntegrationTest extends GatedAccessTestBase {

    private static final String TYPE = "audit-chain.stop";

    @Autowired
    AuditChain chain;

    @Autowired
    SettingsService settings;

    @Autowired
    LockProvider locks;

    private AuditChainFixture fixture;
    private Person alice;
    private Person bob;

    @BeforeEach
    void people() {
        fixture = new AuditChainFixture(jdbc, locks);
        alice = newUser(AuditExportPermissions.CHAIN);
        bob = approver();
        approversAre(bob);
        arm();
        signIn(alice);
    }

    @AfterEach
    void clear() {
        fixture.close();
    }

    private boolean running() {
        signIn(alice);
        return chain.overview().state().running();
    }

    @Test
    void turningItOnIsNeverHeldAndTurningItOffWaitsForASecondPerson() {
        assertThat(chain.start().state().running()).isTrue();

        UUID id = hold(alice, () -> chain.stop());

        assertThat(running()).as("it goes on while the request waits").isTrue();
        assertTraits(TYPE, Trait.GATE_INTEGRITY);
        approve(bob, id);
        awaitState(id, HeldState.SUCCEEDED);
        assertThat(running()).isFalse();
        assertThat(fixture.retentionWaits()).isFalse();
    }

    @Test
    void aShorterRetentionOfTheChainIsHeldLikeTurningItOffAndALongerOneIsAnOrdinarySetting() {
        Person carol = newUser("data:write");
        String key = "lifecycle.audit-chain.retention";

        hold(carol, () -> settings.put(key, "30d"));
        assertTraits("settings.apply", Trait.SETTINGS, Trait.GATE_INTEGRITY);

        hold(carol, () -> settings.put(key, "forever"));
        assertTraits("settings.apply", Trait.SETTINGS);
        assertThat(settings.value(key)).isEqualTo("90d");
    }

    @Test
    void aShorterRetentionOfTheTrailItselfIsHeldInTheSameWay() {
        Person carol = newUser("data:write");
        String key = "lifecycle.audit.retention";
        assertThat(settings.value(key)).isEqualTo("forever");

        hold(carol, () -> settings.put(key, "365d"));

        assertTraits("settings.apply", Trait.SETTINGS, Trait.GATE_INTEGRITY);
        assertThat(settings.value(key)).isEqualTo("forever");
    }

    @Test
    void aRequestForAChainThatWasTurnedOffAndOnSinceIsRefused() {
        chain.start();
        // The same request of the same person would be one request.
        Person dave = newUser(AuditExportPermissions.CHAIN);
        UUID first = hold(alice, () -> chain.stop());
        UUID second = hold(dave, () -> chain.stop());
        approve(bob, first);
        awaitState(first, HeldState.SUCCEEDED);
        signIn(alice);
        chain.start();

        approve(bob, second);

        awaitState(second, HeldState.REFUSED);
        assertThat(running()).isTrue();
    }
}
