package io.github.sudoitir.rahdar.kernel.security;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.LOCKED;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;
import static org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/** The problem types of sign-in, sessions, step-up, users, roles, teams and key rotation (ADR-0260). */
public final class SecurityProblems {

    public static final ProblemType CSRF = ProblemType.define(
            "csrf",
            "CSRF token missing or invalid",
            "A state-changing browser request carried no valid CSRF token. Send the X-XSRF-TOKEN header with the value of the XSRF-TOKEN cookie.",
            FORBIDDEN);

    public static final ProblemType FORBIDDEN_TYPE = ProblemType.define(
            "forbidden",
            "Access denied",
            "The request was refused for lack of permission, before any handler ran. Ask an administrator for the permission the endpoint needs.",
            FORBIDDEN);

    public static final ProblemType MUST_CHANGE_PASSWORD = ProblemType.define(
            "must-change-password",
            "Password change required",
            "The account must set a new password before it can do anything else. Change the password, then sign in again.",
            LOCKED);

    public static final ProblemType MFA_ENROLMENT_REQUIRED = ProblemType.define(
            "mfa-enrolment-required",
            "Two-step verification required",
            "The account is required to use two-step verification and has not set it up. Enrol an authenticator app or passkey, then continue.",
            LOCKED);

    public static final ProblemType SESSION_REQUIRED = ProblemType.define(
            "session-required",
            "Sign in to do this",
            "The action needs a person signed in to the console, not an API token or an assistant. Sign in in a browser and repeat it.",
            FORBIDDEN);

    public static final ProblemType MFA_REQUIRED = ProblemType.define(
            "mfa-required",
            "Two-step verification required",
            "The action needs a session that has passed two-step verification. Verify with your second factor and repeat it.",
            FORBIDDEN);

    public static final ProblemType SECOND_FACTOR_INVALID = ProblemType.define(
            "second-factor-invalid",
            "Code not accepted",
            "The two-step code or recovery code was wrong or already used. Check the code and try again, or use a recovery code.",
            UNAUTHORIZED);

    public static final ProblemType SIGN_IN_EXPIRED = ProblemType.define(
            "sign-in-expired",
            "Sign-in timed out",
            "The half-finished sign-in took too long, so it was dropped. Start the sign-in again.",
            UNAUTHORIZED);

    public static final ProblemType LOGIN_THROTTLED = ProblemType.define(
            "login-throttled",
            "Too many attempts",
            "Too many failed sign-in attempts for this account or address. Wait for the Retry-After seconds and try again.",
            TOO_MANY_REQUESTS);

    public static final ProblemType PASSWORD_POLICY = ProblemType.define(
            "password-policy",
            "Password not accepted",
            "The password does not meet the installation's password policy. The detail says which rule it broke; choose another password.",
            BAD_REQUEST);

    public static final ProblemType REAUTHENTICATION_REQUIRED = ProblemType.define(
            "reauthentication-required",
            "Confirm it is you",
            "The action is sensitive and the sign-in is no longer fresh. Confirm your password or second factor, then repeat it.",
            FORBIDDEN);

    public static final ProblemType REAUTHENTICATION_FAILED = ProblemType.define(
            "reauthentication-failed",
            "Not confirmed",
            "The confirmation of your identity was wrong. Check the password or code and try again.",
            FORBIDDEN);

    public static final ProblemType INVALID_CREDENTIALS = ProblemType.define(
            "invalid-credentials",
            "Authentication failed",
            "The username or password is wrong, or the account is disabled. The answer does not say which. Check them or ask an administrator.",
            UNAUTHORIZED);

    public static final ProblemType INVALID_IDEMPOTENCY_KEY = ProblemType.define(
            "invalid-idempotency-key",
            "Invalid Idempotency-Key",
            "The Idempotency-Key header is not 1 to 255 printable ASCII characters. Send a shorter key, for example a UUID.",
            BAD_REQUEST);

    public static final ProblemType IDEMPOTENCY_UNSUPPORTED = ProblemType.define(
            "idempotency-unsupported",
            "Idempotency-Key not supported",
            "The request cannot be made idempotent: it is a multipart upload or its body is too large to record. Send it without the key.",
            BAD_REQUEST);

    public static final ProblemType IDEMPOTENCY_IN_PROGRESS = ProblemType.define(
            "idempotency-in-progress",
            "Request in progress",
            "A request with this Idempotency-Key is still running. Wait for the Retry-After seconds and send the same request again to get its result.",
            CONFLICT);

    public static final ProblemType IDEMPOTENCY_KEY_REUSED = ProblemType.define(
            "idempotency-key-reused",
            "Idempotency-Key reused",
            "This key was already used for a different request. Send a new key for each new request.",
            UNPROCESSABLE_ENTITY);

    public static final ProblemType DUPLICATE_ROLE_NAME = ProblemType.define(
            "duplicate-role-name", "Conflict", "A role with this name already exists. Choose another name.", CONFLICT);

    public static final ProblemType ROLE_IN_USE = ProblemType.define(
            "role-in-use",
            "Conflict",
            "The role is still granted to a user or used by a team member or share, so the change is refused. Remove those uses first.",
            CONFLICT);

    public static final ProblemType ROLE_MISSING_REQUIREMENTS = ProblemType.define(
            "role-missing-requirements",
            "Conflict",
            "The role holds permissions that need others it lacks. Add the permissions the detail lists.",
            CONFLICT);

    public static final ProblemType TEAM_ROLE_PERMISSIONS = ProblemType.define(
            "team-role-permissions",
            "Conflict",
            "A team role may hold only permissions that act on a queue or address, and team:admin. Remove the others the detail lists.",
            CONFLICT);

    public static final ProblemType BUILTIN_ROLE = ProblemType.define(
            "builtin-role",
            "Conflict",
            "Built-in roles cannot be deleted, and keep their name and permissions. Only whether they require two-step verification can change. Copy the role to change more.",
            CONFLICT);

    public static final ProblemType DUPLICATE_USERNAME = ProblemType.define(
            "duplicate-username",
            "Conflict",
            "A user with this name already exists. Choose another username.",
            CONFLICT);

    public static final ProblemType SELF_REVOKE_ADMIN = ProblemType.define(
            "self-revoke-admin",
            "Conflict",
            "You cannot remove your own administrator grant. Ask another administrator to do it.",
            CONFLICT);

    public static final ProblemType SELF_RESET = ProblemType.define(
            "self-reset",
            "Conflict",
            "You cannot reset your own second factors this way. Use one of your recovery codes, or ask another administrator.",
            CONFLICT);

    public static final ProblemType LAST_ADMIN = ProblemType.define(
            "last-admin",
            "Conflict",
            "The change would leave no enabled global administrator. Make another user an administrator first.",
            CONFLICT);

    public static final ProblemType DUPLICATE_TEAM_PATTERN = ProblemType.define(
            "duplicate-team-pattern",
            "Conflict",
            "The team already owns this pattern on the cluster. Nothing needs to change.",
            CONFLICT);

    public static final ProblemType TEAM_PATTERN_OVERLAP = ProblemType.define(
            "team-pattern-overlap",
            "Conflict",
            "The pattern could match names that another team owns on the cluster, and teams may not own overlapping names. Narrow the pattern.",
            CONFLICT);

    public static final ProblemType TEAM_MEMBER_EXISTS = ProblemType.define(
            "team-member-exists",
            "Conflict",
            "The user or group is already a member of the team. Edit the existing membership instead.",
            CONFLICT);

    public static final ProblemType SHARE_WITH_SELF = ProblemType.define(
            "share-with-self", "Conflict", "A team cannot share with itself. Choose another team.", CONFLICT);

    public static final ProblemType SHARE_OUTSIDE_OWNER = ProblemType.define(
            "share-outside-owner",
            "Conflict",
            "The pattern to share lies outside the patterns the owning team has on the cluster. Share a pattern inside one of them.",
            CONFLICT);

    public static final ProblemType DUPLICATE_TEAM_SHARE = ProblemType.define(
            "duplicate-team-share",
            "Conflict",
            "This pattern is already shared with the team. Edit the existing share instead.",
            CONFLICT);

    public static final ProblemType DUPLICATE_TEAM_NAME = ProblemType.define(
            "duplicate-team-name", "Conflict", "A team with this name already exists. Choose another name.", CONFLICT);

    public static final ProblemType NOT_A_TEAM_ROLE = ProblemType.define(
            "not-a-team-role",
            "Conflict",
            "The role is not marked team-assignable, so it cannot be used in a team. Mark it team-assignable first.",
            CONFLICT);

    public static final ProblemType NO_PASSKEY = ProblemType.define(
            "no-passkey",
            "Conflict",
            "The account has no passkey to sign in with. Use an authenticator code or a recovery code instead.",
            CONFLICT);

    public static final ProblemType ROTATION_RUNNING = ProblemType.define(
            "rotation-running",
            "Conflict",
            "A key rotation is already running. Wait for it to finish before starting or resuming another.",
            CONFLICT);

    public static final ProblemType NO_NEWER_KEY = ProblemType.define(
            "no-newer-key",
            "Conflict",
            "The key provider holds no key version newer than the one in use, so there is nothing to rotate to. Add a newer key version to the provider first.",
            CONFLICT);

    public static final ProblemType SERVICE_ACCOUNT_RELEASES_DIFFER = ProblemType.define(
            "service-account-releases-differ",
            "Conflict",
            "An instance of an older release still runs, and it would take a service account for a person. Finish the upgrade, then create the account.",
            CONFLICT);

    private SecurityProblems() {}
}
