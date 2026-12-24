package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.feature.apitokens.ApiTokenService;
import io.github.sudoitir.rahdar.feature.apitokens.TokenExpiry;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.security.Grant;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.TokenGrant;
import io.github.sudoitir.rahdar.kernel.security.internal.ServiceAccountService;
import io.github.sudoitir.rahdar.kernel.security.internal.UserService;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.CreateUserRequest;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Two people decide, also when a service account asks: whoever could have used its key is not the second one. */
class ServiceAccountApprovalIntegrationTest extends GatedAccessTestBase {

    @Autowired
    ServiceAccountService serviceAccounts;

    @Autowired
    UserService userService;

    @Autowired
    ApiTokenService tokens;

    private Person accountOf(Person creator) {
        signIn(creator);
        var view = serviceAccounts.create("svc-" + UUID.randomUUID());
        UUID role = userRoles.findByIdUserId(creator.id()).getFirst().getRoleId();
        userRoles.save(new UserRoleEntity(view.id(), role, "GLOBAL", ScopeIds.GLOBAL));
        return new Person(view.id(), view.name());
    }

    private UUID mintAs(Person minter, Person account) {
        signIn(minter);
        TokenGrant grant = TokenGrant.of(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, GateTestKit.APPROVER_PERMISSION);
        return tokens.mintForService(
                        account.id(),
                        minter.id(),
                        "key",
                        TokenExpiry.at(Instant.now().plusSeconds(3600)),
                        List.of(grant),
                        List.of(),
                        true)
                .entity()
                .getId();
    }

    private Runnable createSomeone() {
        String name = "made-" + UUID.randomUUID();
        return () -> userService.create(new CreateUserRequest(name, name + "@example.test", PASSWORD));
    }

    @Test
    void whoeverCreatedTheAccountOrSawAKeyMayNotApproveWhatItAsksFor() {
        Person creator = approver();
        Person minter = approver();
        Person rotator = approver();
        Person stranger = approver();
        Person account = accountOf(creator);
        UUID token = mintAs(minter, account);
        signIn(rotator);
        tokens.rotateOfService(account.id(), rotator.id(), token, true);
        tokens.revokeAllOf(account.id()); // a revoked key was still seen
        approversAre(creator, minter, rotator, stranger);
        arm();

        UUID held = hold(account, createSomeone());

        for (Person insider : List.of(creator, minter, rotator)) {
            assertThatThrownBy(() -> approve(insider, held)).hasMessageContaining("service account");
        }
        approve(stranger, held);
        awaitState(held, HeldState.SUCCEEDED);
    }

    @Test
    void theSecondAccountOfSomebodyWhoSawAKeyMayNotApprove() {
        Person creator = approver();
        Person otherAccount = approver();
        jdbc.update(
                "UPDATE app_user SET email = (SELECT upper(email) FROM app_user WHERE id = ?) WHERE id = ?",
                creator.id(),
                otherAccount.id());
        Person account = accountOf(creator);
        approversAre(otherAccount, approver());
        arm();

        UUID held = hold(account, createSomeone());

        assertThatThrownBy(() -> approve(otherAccount, held)).hasMessageContaining("service account");
        assertThat(approvals.get(held).view().state()).isEqualTo(HeldState.HELD);
    }

    @Test
    void ownKeysDoNotMakeAPersonAServiceAccountInTheReason() {
        Person asker = approver();
        Person otherAccount = approver();
        jdbc.update(
                "UPDATE app_user SET email = (SELECT email FROM app_user WHERE id = ?) WHERE id = ?",
                asker.id(),
                otherAccount.id());
        signIn(asker);
        TokenGrant grant = TokenGrant.of(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, GateTestKit.APPROVER_PERMISSION);
        tokens.mint(
                asker.id(), "own", TokenExpiry.at(Instant.now().plusSeconds(3600)), List.of(grant), List.of(), true);
        approversAre(otherAccount, approver());
        arm();

        UUID held = hold(asker, createSomeone());

        assertThatThrownBy(() -> approve(otherAccount, held)).hasMessageContaining("the requester's email address");
    }

    @Test
    void anAccessChangeByWhoeverKnowsTheKeyEndsTheAccountsRequest() {
        Person creator = approver();
        Person stranger = approver();
        Person account = accountOf(creator);
        approversAre(stranger);
        arm();
        UUID held = hold(account, createSomeone());

        signIn(creator);
        accessChanges.changedFor(stranger.id());

        assertThatThrownBy(() -> approve(stranger, held)).hasMessageContaining("changed another user's access");
    }

    @Test
    void anAccessChangeByAnAccountTheRequesterKnowsEndsTheirRequest() {
        Person asker = approver();
        Person stranger = approver();
        Person account = accountOf(approver());
        mintAs(asker, account);
        approversAre(stranger);
        arm();
        UUID held = hold(asker, createSomeone());

        signIn(account);
        accessChanges.changedFor(stranger.id());

        assertThatThrownBy(() -> approve(stranger, held)).hasMessageContaining("changed another user's access");
    }

    @Test
    void rotatingAKeyWaitsForASecondPersonLikeCreatingOne() {
        Person asker = approver();
        Person approver = approver();
        Person account = accountOf(approver());
        UUID token = mintAs(approver(), account);
        approversAre(approver);
        arm();

        UUID held = hold(asker, () -> tokens.rotateOfService(account.id(), asker.id(), token, true));
        approve(approver, held);
        signIn(asker);
        var rotated = tokens.rotateOfService(account.id(), asker.id(), token, true);

        assertThat(rotated.plaintext()).isNotBlank();
        assertThat(stateOf(held)).isEqualTo(HeldState.SUCCEEDED);
    }

    @Test
    void aKeyWithALifetimeInDaysIsStillTheApprovedOneWhenItIsAskedForAgain() {
        Person asker = approver();
        Person approver = approver();
        Person account = accountOf(approver());
        TokenGrant grant = TokenGrant.of(Grant.ScopeType.GLOBAL, ScopeIds.GLOBAL, GateTestKit.APPROVER_PERMISSION);
        approversAre(approver);
        arm();

        UUID held = hold(
                asker,
                () -> tokens.mintForService(
                        account.id(), asker.id(), "ci", TokenExpiry.inDays(30), List.of(grant), List.of(), true));
        approve(approver, held);
        signIn(asker);
        var made = tokens.mintForService(
                account.id(), asker.id(), "ci", TokenExpiry.inDays(30), List.of(grant), List.of(), true);

        assertThat(stateOf(held)).isEqualTo(HeldState.SUCCEEDED);
        assertThat(made.entity().getExpiresAt())
                .isBetween(
                        Instant.now().plus(29, ChronoUnit.DAYS), Instant.now().plus(30, ChronoUnit.DAYS));
    }

    @Test
    void anAccountCreatedOnApprovalBelongsToWhoeverAsked() {
        Person asker = approver();
        Person approver = approver();
        approversAre(approver);
        arm();
        String name = "svc-" + UUID.randomUUID();

        UUID held = hold(asker, () -> serviceAccounts.create(name));
        approve(approver, held);
        awaitState(held, HeldState.SUCCEEDED);

        assertThat(jdbc.queryForObject("SELECT created_by FROM app_user WHERE username = ?", UUID.class, name))
                .isEqualTo(asker.id());
    }
}
