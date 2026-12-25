package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.plugin.IdentityProviderListing;
import io.github.sudoitir.rahdar.kernel.security.AccessChanges;
import io.github.sudoitir.rahdar.kernel.security.AccountLockout;
import io.github.sudoitir.rahdar.kernel.security.AdministrationAudit;
import io.github.sudoitir.rahdar.kernel.security.PasswordRules;
import io.github.sudoitir.rahdar.kernel.security.PersonalTokens;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.SecondFactors;
import io.github.sudoitir.rahdar.kernel.security.SecurityProblems;
import io.github.sudoitir.rahdar.kernel.security.ServiceAccounts;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.CreateUserRequest;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.GrantRequest;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.GrantSummary;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.UserView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * User administration: create/disable local accounts and grant/revoke role
 * assignments (authorization spec). The last-global-administrator guards are
 * the load-bearing safety net for the fully-dynamic permission model
 * (design.md decision 4) — enforced here, in the same transaction as the
 * mutation, never left to the UI alone (ADR-0022 precedent).
 */
@Service
@RequiredArgsConstructor
public class UserService {

    private static final String GLOBAL_SCOPE = "GLOBAL";

    private final AppUserRepository users;
    private final RoleRepository roles;
    private final UserRoleRepository userRoles;
    private final PasswordEncoder passwordEncoder;
    private final AdministrationAudit audit;
    private final AccountLockout lockout;
    private final SessionTerminator sessions;
    private final Optional<PasswordRules> passwordRules;
    private final Optional<SecondFactors> secondFactors;
    private final Optional<PersonalTokens> personalTokens;
    private final IdentityProviderListing providers;
    private final AccessChanges accessChanges;
    private final OperationGate gate;
    private final GatedWrites writes;
    private final AccessStates states;

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    @Transactional(readOnly = true)
    public List<UserView> list() {
        Set<String> credential = credentialProviders();
        return users.findByProviderIdNotOrderByUsername(ServiceAccounts.PROVIDER).stream()
                .map(u -> toView(u, lockOf(u), credential))
                .toList();
    }

    @Gated("user.create")
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserView create(CreateUserRequest request) {
        requireNewUser(request);
        return gate.run(
                Operation.of(new UserOperations.CreateUser(request.username(), request.email(), request.password())),
                writes.inTx(() -> createNow(request)));
    }

    private void requireNewUser(CreateUserRequest request) {
        if (users.existsByUsernameIgnoreCase(request.username())) {
            throw new ConflictException(
                    SecurityProblems.DUPLICATE_USERNAME, "A user named '" + request.username() + "' already exists.");
        }
        passwordRules.ifPresent(rules -> rules.check(request.username(), request.password()));
    }

    private UserView createNow(CreateUserRequest request) {
        requireNewUser(request);
        AppUserEntity user =
                AppUserEntity.local(request.username(), request.email(), passwordEncoder.encode(request.password()));
        user.setMustChangePassword(true);
        users.save(user);
        audit.changed("USER_CREATE", "user", user.getUsername(), null);
        return toView(user);
    }

    @Gated("user.disable")
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserView disable(UUID userId) {
        return gate.run(Operation.of(planDisable(userId)), writes.inTx(() -> setDisabled(userId, true)));
    }

    /** What {@link #disable} would change. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserOperations.DisableUser planDisable(UUID userId) {
        guardNotLastAdmin(requireUser(userId), "disable");
        return new UserOperations.DisableUser(userId);
    }

    @Gated("user.enable")
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserView enable(UUID userId) {
        return gate.run(Operation.of(planEnable(userId)), writes.inTx(() -> setDisabled(userId, false)));
    }

    /** What {@link #enable} would change. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserOperations.EnableUser planEnable(UUID userId) {
        requireUser(userId);
        return new UserOperations.EnableUser(userId);
    }

    private UserView setDisabled(UUID userId, boolean disabled) {
        AppUserEntity user = requireUser(userId);
        if (disabled) {
            guardNotLastAdmin(user, "disable");
        }
        user.setDisabled(disabled);
        users.save(user);
        audit.changed(disabled ? "USER_DISABLE" : "USER_ENABLE", "user", user.getUsername(), null);
        accessChanges.changedFor(userId);
        if (disabled) {
            sessions.endSessionsOf(List.of(user.getUsername()));
            secondFactors.ifPresent(f -> f.revokeTrustedDevices(userId, "account disabled"));
        }
        return toView(user);
    }

    /** Lift the account lock and the sign-in throttle for the user, so they can try again at once. */
    @Gated("user.unlock")
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserView unlock(UUID userId) {
        return gate.run(Operation.of(planUnlock(userId)), writes.inTx(() -> unlockNow(userId)));
    }

    /** What {@link #unlock} would change. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserOperations.UnlockUser planUnlock(UUID userId) {
        requireUser(userId);
        return new UserOperations.UnlockUser(userId);
    }

    private UserView unlockNow(UUID userId) {
        AppUserEntity user = requireUser(userId);
        lockout.unlock(user.getId(), user.getUsername());
        audit.changed("ACCOUNT_UNLOCK", "user", user.getUsername(), null);
        // The entity still holds the lock it was loaded with; the columns are written by SQL, not through it.
        return toView(user, null, credentialProviders());
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public void addGrant(UUID userId, GrantRequest request) {
        gatedGrant(planGrant(userId, request));
    }

    /** Runs a grant of the role as it was when it was asked for. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public void replay(UserOperations.GrantRole p) {
        gatedGrant(p);
    }

    @Gated("user.grant")
    private void gatedGrant(UserOperations.GrantRole p) {
        GrantRequest request = new GrantRequest(p.roleId(), p.scopeType(), p.scopeId());
        gate.run(
                Operation.of(p),
                writes.inTxVoid(
                        p.seen(),
                        () -> states.grant(p.userId(), p.roleId(), p.scopeType(), p.scopeId()),
                        () -> addGrantNow(p.userId(), request)));
    }

    /** What {@link #addGrant} would change. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserOperations.GrantRole planGrant(UUID userId, GrantRequest request) {
        requireUser(userId);
        roles.findById(request.roleId()).orElseThrow(() -> new NotFoundException("role", request.roleId()));
        UUID scopeId = ScopeIds.of(request.scopeType(), request.scopeId());
        return new UserOperations.GrantRole(
                userId,
                request.roleId(),
                request.scopeType(),
                scopeId,
                states.grant(userId, request.roleId(), request.scopeType(), scopeId));
    }

    private void addGrantNow(UUID userId, GrantRequest request) {
        AppUserEntity user = requireUser(userId);
        RoleEntity role =
                roles.findById(request.roleId()).orElseThrow(() -> new NotFoundException("role", request.roleId()));
        UUID scopeId = ScopeIds.of(request.scopeType(), request.scopeId());
        userRoles.save(new UserRoleEntity(userId, role.getId(), request.scopeType(), scopeId));
        audit.changed(
                "GRANT_ADD",
                "user",
                user.getUsername(),
                Map.of("role", role.getName(), "scopeType", request.scopeType()));
        accessChanges.changedFor(userId);
        if (role.isRequiresMfa()) {
            // Sessions signed in before the grant never verified a second factor; the next sign-in enforces it.
            sessions.endSessionsOf(List.of(user.getUsername()));
        }
    }

    @Gated("user.revoke")
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public void removeGrant(UUID userId, UUID roleId, String scopeType, UUID scopeId) {
        UserOperations.RevokeRole revoke = planRevoke(userId, roleId, scopeType, scopeId);
        gate.run(
                Operation.of(revoke),
                writes.inTxVoid(() -> removeGrantNow(userId, roleId, scopeType, revoke.scopeId())));
    }

    /** What {@link #removeGrant} would change. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserOperations.RevokeRole planRevoke(UUID userId, UUID roleId, String scopeType, UUID scopeId) {
        UUID resolvedScopeId = ScopeIds.of(scopeType, scopeId);
        requireRevocable(userId, roleId, scopeType);
        return new UserOperations.RevokeRole(userId, roleId, scopeType, resolvedScopeId);
    }

    private void removeGrantNow(UUID userId, UUID roleId, String scopeType, UUID resolvedScopeId) {
        AppUserEntity user = requireRevocable(userId, roleId, scopeType);
        RoleEntity role = roles.findById(roleId).orElseThrow(() -> new NotFoundException("role", roleId));
        // By what each reaches: a global grant stored with another id is as global as the others.
        userRoles.deleteAll(userRoles.findByIdUserId(userId).stream()
                .filter(held -> held.getRoleId().equals(roleId)
                        && held.getScopeType().equals(scopeType)
                        && ScopeIds.of(scopeType, held.getScopeId()).equals(resolvedScopeId))
                .toList());
        audit.changed(
                "GRANT_REMOVE", "user", user.getUsername(), Map.of("role", role.getName(), "scopeType", scopeType));
        accessChanges.changedFor(userId);
        sessions.endSessionsOf(List.of(user.getUsername()));
    }

    /** The checks a revoke must pass; they read state, so they run before the gate and again when it runs. */
    private AppUserEntity requireRevocable(UUID userId, UUID roleId, String scopeType) {
        AppUserEntity user = requireUser(userId);
        RoleEntity role = roles.findById(roleId).orElseThrow(() -> new NotFoundException("role", roleId));

        boolean isGlobalAdminGrant =
                GLOBAL_SCOPE.equals(scopeType) && role.getName().equals("ADMIN");
        if (isGlobalAdminGrant) {
            guardNotLastAdmin(user, "strip the administrator role from");
            RahdarPrincipal principal = currentPrincipalOrNull();
            if (principal != null && userId.equals(principal.userId())) {
                throw new ConflictException(
                        SecurityProblems.SELF_REVOKE_ADMIN, "You cannot remove your own administrator grant.");
            }
        }
        return user;
    }

    /**
     * Remove a user's second factors, as an administrator does when they lost their device: the
     * authenticator app, passkeys, recovery codes and trusted devices go, their API tokens are revoked
     * and their sessions end, so at the next sign-in they enrol again if their role requires a factor.
     * The caller has checked what is bound to the request (the step-up, and that the administrator's own
     * session verified a factor when the target must hold one): the web layer does, so a replay can run
     * this. It is never for one's own account, where recovery codes are the way.
     */
    @Gated("user.reset-second-factors")
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public UserView resetSecondFactors(UUID userId) {
        requireResettable(userId);
        return gate.run(
                Operation.of(new UserOperations.ResetSecondFactors(userId)),
                writes.inTx(() -> resetSecondFactorsNow(userId)));
    }

    /** Whether the user must hold a second factor; the web layer asks it before the request reaches the gate. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public boolean mustHoldSecondFactor(UUID userId) {
        return secondFactors.map(f -> f.required(userId)).orElse(false);
    }

    private AppUserEntity requireResettable(UUID userId) {
        AppUserEntity user = requireUser(userId);
        RahdarPrincipal actor = currentPrincipalOrNull();
        if (actor != null && userId.equals(actor.userId())) {
            throw new ConflictException(
                    SecurityProblems.SELF_RESET, "Use one of your recovery codes, or ask another administrator.");
        }
        return user;
    }

    private UserView resetSecondFactorsNow(UUID userId) {
        AppUserEntity user = requireResettable(userId);
        secondFactors.ifPresent(f -> f.reset(userId));
        int tokens = personalTokens.map(t -> t.revokeAllOf(userId)).orElse(0);
        sessions.endSessionsOf(List.of(user.getUsername()));
        audit.changed("MFA_RESET", "user", user.getUsername(), Map.of("tokensRevoked", tokens));
        return toView(user);
    }

    private void guardNotLastAdmin(AppUserEntity user, String verb) {
        RoleEntity admin = roles.findByName("ADMIN").orElseThrow(() -> new IllegalStateException("ADMIN role missing"));
        long adminHolders = userRoles.findByIdRoleId(admin.getId()).stream()
                .filter(ur -> GLOBAL_SCOPE.equals(ur.getScopeType()))
                .map(UserRoleEntity::getUserId)
                .distinct()
                .filter(id -> users.findById(id)
                        .map(u -> !u.isDisabled() && !u.isService())
                        .orElse(false))
                .count();
        boolean userHoldsAdmin = userRoles.findByIdUserId(user.getId()).stream()
                .anyMatch(ur -> ur.getRoleId().equals(admin.getId()) && GLOBAL_SCOPE.equals(ur.getScopeType()));
        if (!user.isService() && userHoldsAdmin && adminHolders <= 1) {
            throw new ConflictException(
                    SecurityProblems.LAST_ADMIN, "Cannot " + verb + " the last enabled global administrator.");
        }
    }

    private static RahdarPrincipal currentPrincipalOrNull() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof RahdarPrincipal p ? p : null;
    }

    private AppUserEntity requireUser(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new NotFoundException("user", userId));
    }

    private UserView toView(AppUserEntity user) {
        return toView(user, lockOf(user), credentialProviders());
    }

    private static Instant lockOf(AppUserEntity user) {
        Instant lock = user.getLockedUntil();
        return lock != null && lock.isAfter(Instant.now()) ? lock : null;
    }

    /** The ids of the providers that check a password: what makes an account a password account. */
    private Set<String> credentialProviders() {
        return providers.providers().stream()
                .filter(p -> IdentityProviderListing.CREDENTIAL.equals(p.kind()))
                .map(IdentityProviderListing.Entry::id)
                .collect(Collectors.toSet());
    }

    private UserView toView(AppUserEntity user, Instant lockedUntil, Set<String> credentialProviders) {
        return new UserView(
                user.getId(),
                user.getUsername(),
                user.getEmail(),
                user.getProviderId(),
                user.isDisabled(),
                user.isMustChangePassword(),
                lockedUntil,
                secondFactors.map(f -> f.enrolledMethods(user.getId())).orElse(List.of()),
                secondFactors.map(f -> f.required(user.getId())).orElse(false),
                credentialProviders.contains(user.getProviderId()),
                grantsOf(user.getId()));
    }

    List<GrantSummary> grantsOf(UUID userId) {
        return userRoles.findByIdUserId(userId).stream()
                .map(ur -> new GrantSummary(
                        roles.findById(ur.getRoleId()).map(RoleEntity::getName).orElse("?"),
                        ur.getRoleId(),
                        ur.getScopeType(),
                        GLOBAL_SCOPE.equals(ur.getScopeType()) || ScopeIds.GLOBAL.equals(ur.getScopeId())
                                ? null
                                : ur.getScopeId()))
                .distinct()
                .toList();
    }
}
