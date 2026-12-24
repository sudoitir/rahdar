package io.github.sudoitir.rahdar.kernel.security;

/**
 * Accounts for pipelines and scripts, which belong to no person. One is a user row with roles, teams and API tokens of its
 * own, and no way to sign in: its provider is none that signs anybody in, and it has no password and no subject. It is
 * never counted as an approver or an administrator and is never notified, and nobody who created it or was shown one of
 * its tokens may approve what it asks for.
 */
public final class ServiceAccounts {

    /**
     * The {@code provider_id} of a service account. The {@code #} keeps it apart from every provider that signs people in:
     * a single sign-on registration's id is part of an address, and a plugin's starts with the plugin's own id.
     */
    public static final String PROVIDER = "#service";

    private ServiceAccounts() {}

    public static boolean is(String providerId) {
        return PROVIDER.equals(providerId);
    }
}
