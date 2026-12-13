package io.github.sudoitir.rahdar.feature.identitylocal;

import static org.springframework.http.HttpStatus.CONFLICT;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of second-factor enrolment for local accounts (ADR-0260). */
public final class IdentityLocalProblems {

    public static final ProblemType PASSKEYS_UNAVAILABLE = ProblemType.define(
            "passkeys-unavailable",
            "Conflict",
            "Passkeys are not available on this installation, because no relying party is configured. Use an authenticator app, or ask an administrator to configure passkeys.",
            CONFLICT);

    public static final ProblemType NO_PENDING_TOTP = ProblemType.define(
            "no-pending-totp",
            "Conflict",
            "There is no authenticator set-up waiting for a code, or it was already confirmed. Start the set-up again.",
            CONFLICT);

    public static final ProblemType NO_TOTP = ProblemType.define(
            "no-totp",
            "Conflict",
            "The account has no authenticator app to remove. Nothing needs to change.",
            CONFLICT);

    public static final ProblemType MFA_NOT_ENROLLED = ProblemType.define(
            "mfa-not-enrolled",
            "Conflict",
            "Recovery codes belong to a second factor and the account has none. Set up an authenticator app or a passkey first.",
            CONFLICT);

    public static final ProblemType LAST_FACTOR_REQUIRED = ProblemType.define(
            "last-factor-required",
            "Conflict",
            "The account must use two-step verification, so its last factor cannot be removed. Add another way to sign in first.",
            CONFLICT);

    public static final ProblemType MFA_NOT_PASSWORD_ACCOUNT = ProblemType.define(
            "mfa-not-password-account",
            "Conflict",
            "The account signs in through another provider, which manages two-step verification. Change it there.",
            CONFLICT);

    private IdentityLocalProblems() {}
}
