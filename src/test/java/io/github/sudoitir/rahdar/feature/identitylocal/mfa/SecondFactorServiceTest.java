package io.github.sudoitir.rahdar.feature.identitylocal.mfa;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.plugin.IdentityProviderListing;
import io.github.sudoitir.rahdar.kernel.plugin.IdentityProviderListing.Entry;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.UserAccounts;
import io.github.sudoitir.rahdar.kernel.security.UserAccounts.Account;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** Who is required to hold a second factor (ADR-0143, ADR-0156): password accounts holding a role that requires one, nobody else. */
class SecondFactorServiceTest {

    private final UserAccounts accounts = mock(UserAccounts.class);
    private final IdentityProviderListing providers = () -> List.of(
            new Entry("local", "CREDENTIAL", "Password", null),
            new Entry("acme:corp", "CREDENTIAL", "Corporate directory", null),
            new Entry("oidc-corp", "REDIRECT", "Corporate SSO", "/oauth2/authorization/corp"));
    private final TotpStore totp = mock(TotpStore.class);
    private final SecondFactorService factors = new SecondFactorService(
            totp,
            mock(Passkeys.class),
            mock(RecoveryCodes.class),
            mock(TrustedDevices.class),
            accounts,
            listing(providers),
            mock(AuditService.class),
            mock(ActorResolver.class));
    private final UUID id = UUID.randomUUID();

    private void account(String providerId, boolean holdsMfaRole) {
        when(accounts.byId(id)).thenReturn(Optional.of(new Account(id, "u", null, false, false, providerId, null)));
        when(accounts.holdsMfaRole(id)).thenReturn(holdsMfaRole);
    }

    @Test
    void aLocalAccountHoldingARoleThatRequiresMfaIsRequired() {
        account("local", true);

        assertThat(factors.required(id)).isTrue();
    }

    @Test
    void aLocalAccountWithoutSuchARoleIsNot() {
        account("local", false);

        assertThat(factors.required(id)).isFalse();
    }

    @Test
    void aPluginsSignInAccountHoldingARoleThatRequiresMfaIsRequired() {
        account("acme:corp", true);

        assertThat(factors.required(id)).isTrue();
    }

    @Test
    void aSingleSignOnAccountIsNeverRequiredBecauseItsProviderDoesMfa() {
        account("oidc-corp", true);

        assertThat(factors.required(id)).isFalse();
    }

    @Test
    void onlyAPasswordAccountWithAFactorCanProveOne() {
        account("acme:corp", false);
        assertThat(factors.canProve(id)).as("nothing set up").isFalse();
        when(totp.hasActive(id)).thenReturn(true);
        assertThat(factors.canProve(id)).as("a directory account signs in here").isTrue();

        account("oidc-corp", false);
        assertThat(factors.canProve(id))
                .as("nothing here ever asks a single sign-on account")
                .isFalse();
    }

    @Test
    void anUnknownAccountIsNot() {
        when(accounts.byId(id)).thenReturn(Optional.empty());

        assertThat(factors.required(id)).isFalse();
    }

    private static ObjectProvider<IdentityProviderListing> listing(IdentityProviderListing listing) {
        return new StaticListableBeanFactory(Map.of("listing", listing)).getBeanProvider(IdentityProviderListing.class);
    }
}
