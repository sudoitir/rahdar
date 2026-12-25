package io.github.sudoitir.rahdar.kernel.security.internal;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.AccessOperation;
import io.github.sudoitir.rahdar.kernel.security.SecondFactors;
import io.github.sudoitir.rahdar.kernel.security.SessionFacts;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.AppUserRepository;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.CreateUserRequest;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.GrantRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The gated operations of {@link UserService}. */
@Configuration(proxyBeanMethods = false)
class UserOperations {

    private static final String USER_ID = "The id of the user.";

    record CreateUser(String username, String email, String password) {

        /** The password is never printed. */
        @Override
        public String toString() {
            return "CreateUser[username=" + username + ", email=" + email + ", password=" + SecretRedactor.MASK + "]";
        }
    }

    /** @param createdBy who asked, kept so that they may never approve what the account asks for */
    record CreateServiceAccount(String name, UUID createdBy) {}

    record DisableUser(UUID userId) {}

    record EnableUser(UUID userId) {}

    record UnlockUser(UUID userId) {}

    record ResetSecondFactors(UUID userId) {}

    record GrantRole(UUID userId, UUID roleId, String scopeType, UUID scopeId, String seen) {}

    record RevokeRole(UUID userId, UUID roleId, String scopeType, UUID scopeId) {}

    private final AppUserRepository users;
    private final AccessStates states;
    private final AccessWords words;
    private final ApproverAccess approvers;
    private final Optional<SecondFactors> secondFactors;

    UserOperations(
            AppUserRepository users,
            AccessStates states,
            AccessWords words,
            ApproverAccess approvers,
            Optional<SecondFactors> secondFactors) {
        this.users = users;
        this.states = states;
        this.words = words;
        this.approvers = approvers;
        this.secondFactors = secondFactors;
    }

    @Bean
    GatedOperation<CreateUser> userCreateOperation(UserService service) {
        return new AccessOperation<>("user.create", CreateUser.class) {
            @Override
            public String summary(CreateUser p) {
                return "Create user " + p.username();
            }

            @Override
            public List<DisplayRow> display(CreateUser p) {
                return List.of(
                        DisplayRow.of("Username", p.username()),
                        DisplayRow.of("Email", p.email()),
                        DisplayRow.of("Initial password", "(hidden)"));
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of("/password");
            }

            @Override
            public Effect estimate(CreateUser p) {
                return new Effect(1, "user", etag(p.username().toLowerCase()), null);
            }

            @Override
            public void replay(CreateUser p) {
                service.create(new CreateUserRequest(p.username(), p.email(), p.password()));
            }
        };
    }

    @Bean
    GatedOperation<CreateServiceAccount> serviceAccountCreateOperation(ServiceAccountService service) {
        return new AccessOperation<>("service-account.create", CreateServiceAccount.class) {
            @Override
            public String summary(CreateServiceAccount p) {
                return "Create service account " + p.name();
            }

            @Override
            public List<DisplayRow> display(CreateServiceAccount p) {
                return List.of(DisplayRow.of("Name", p.name()));
            }

            @Override
            public Effect estimate(CreateServiceAccount p) {
                return new Effect(1, "service account", etag(p.name().toLowerCase()), null);
            }

            @Override
            public void replay(CreateServiceAccount p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<DisableUser> userDisableOperation(UserService service) {
        return new AccessOperation<>("user.disable", DisableUser.class) {
            @Override
            public Set<Trait> traits(DisableUser p) {
                return access(approvers.armed());
            }

            @Override
            public String summary(DisableUser p) {
                return "Disable user " + user(p.userId()).getUsername();
            }

            @Override
            public List<DisplayRow> display(DisableUser p) {
                return ChangedRows.of(
                        DisplayRow.of("User", user(p.userId()).getUsername()),
                        new DisplayRow("Account", account(p.userId()), "disabled"));
            }

            @Override
            public Effect estimate(DisableUser p) {
                return new Effect(1, "user", etag(p.userId(), user(p.userId()).isDisabled()), "Ends their sessions.");
            }

            @Override
            public void replay(DisableUser p) {
                service.disable(p.userId());
            }
        };
    }

    @Bean
    GatedOperation<EnableUser> userEnableOperation(UserService service) {
        return new AccessOperation<>("user.enable", EnableUser.class) {
            @Override
            public Set<Trait> traits(EnableUser p) {
                return access(approvers.userHoldsApproval(p.userId()));
            }

            @Override
            public String summary(EnableUser p) {
                return "Enable user " + user(p.userId()).getUsername();
            }

            @Override
            public List<DisplayRow> display(EnableUser p) {
                return ChangedRows.of(
                        DisplayRow.of("User", user(p.userId()).getUsername()),
                        new DisplayRow("Account", account(p.userId()), "enabled"));
            }

            @Override
            public Effect estimate(EnableUser p) {
                return new Effect(1, "user", etag(p.userId(), user(p.userId()).isDisabled()), null);
            }

            @Override
            public void replay(EnableUser p) {
                service.enable(p.userId());
            }
        };
    }

    @Bean
    GatedOperation<UnlockUser> userUnlockOperation(UserService service) {
        return new AccessOperation<>("user.unlock", UnlockUser.class) {
            @Override
            public String summary(UnlockUser p) {
                return "Unlock user " + user(p.userId()).getUsername();
            }

            @Override
            public List<DisplayRow> display(UnlockUser p) {
                Instant until = user(p.userId()).getLockedUntil();
                return ChangedRows.of(
                        DisplayRow.of("User", user(p.userId()).getUsername()),
                        new DisplayRow(
                                "Sign-in",
                                until != null && until.isAfter(Instant.now()) ? "locked until " + until : "not locked",
                                "not locked"));
            }

            /** Pinned to the user, not to the lock: each failed sign-in moves it, and must not prevent this. */
            @Override
            public Effect estimate(UnlockUser p) {
                return new Effect(1, "user", etag(p.userId()), null);
            }

            @Override
            public void replay(UnlockUser p) {
                service.unlock(p.userId());
            }
        };
    }

    @Bean
    GatedOperation<ResetSecondFactors> userResetSecondFactorsOperation(UserService service) {
        return new AccessOperation<>("user.reset-second-factors", ResetSecondFactors.class) {
            @Override
            public String summary(ResetSecondFactors p) {
                return "Reset the second factors of " + user(p.userId()).getUsername();
            }

            @Override
            public List<DisplayRow> display(ResetSecondFactors p) {
                return ChangedRows.of(
                        DisplayRow.of("User", user(p.userId()).getUsername()),
                        new DisplayRow("Second factors", factors(p.userId()), "none"));
            }

            @Override
            public Effect estimate(ResetSecondFactors p) {
                return new Effect(
                        1,
                        "user",
                        etag(p.userId(), factors(p.userId())),
                        "Removes their authenticator, passkeys, recovery codes and trusted devices, revokes their API"
                                + " tokens and ends their sessions.");
            }

            @Override
            public void replay(ResetSecondFactors p) {
                service.resetSecondFactors(p.userId());
            }
        };
    }

    @Bean
    GatedOperation<GrantRole> userGrantOperation(UserService service) {
        return new AccessOperation<>("user.grant", GrantRole.class) {
            @Override
            public Set<Trait> traits(GrantRole p) {
                return access(approvers.roleGrantsApproval(p.roleId()));
            }

            @Override
            public String summary(GrantRole p) {
                return "Give " + user(p.userId()).getUsername() + " the role " + role(p.roleId());
            }

            @Override
            public List<DisplayRow> display(GrantRole p) {
                boolean held = states.held(p.userId(), p.roleId(), p.scopeType(), p.scopeId());
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of("User", user(p.userId()).getUsername()));
                ChangedRows.add(rows, "Role", held ? role(p.roleId()) : null, role(p.roleId()));
                rows.add(DisplayRow.of("Scope", words.scope(p.scopeType(), p.scopeId())));
                List<String> permissions = words.permissions(p.roleId());
                rows.addAll(words.permissionRows(held ? permissions : List.of(), permissions));
                return rows;
            }

            @Override
            public Effect estimate(GrantRole p) {
                boolean held = states.held(p.userId(), p.roleId(), p.scopeType(), p.scopeId());
                String detail = null;
                if (words.role(p.roleId()).isRequiresMfa()) {
                    detail = (held ? "They already hold it here. " : "")
                            + "The role needs a second factor, so their sessions end and they sign in again.";
                } else if (held) {
                    detail = "They already hold it here, so nothing changes.";
                }
                return new Effect(1, "grant", states.grant(p.userId(), p.roleId(), p.scopeType(), p.scopeId()), detail);
            }

            @Override
            public void replay(GrantRole p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<RevokeRole> userRevokeOperation(UserService service) {
        return new AccessOperation<>("user.revoke", RevokeRole.class) {
            @Override
            public Set<Trait> traits(RevokeRole p) {
                return access(approvers.roleGrantsApproval(p.roleId()));
            }

            @Override
            public String summary(RevokeRole p) {
                return "Remove the role " + role(p.roleId()) + " from "
                        + user(p.userId()).getUsername();
            }

            @Override
            public List<DisplayRow> display(RevokeRole p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of("User", user(p.userId()).getUsername()));
                rows.add(new DisplayRow("Role", role(p.roleId()), null));
                rows.add(DisplayRow.of("Scope", words.scope(p.scopeType(), p.scopeId())));
                rows.addAll(words.permissionRows(words.permissions(p.roleId()), List.of()));
                return rows;
            }

            @Override
            public Effect estimate(RevokeRole p) {
                return new Effect(
                        1,
                        "grant",
                        states.grant(p.userId(), p.roleId(), p.scopeType(), p.scopeId()),
                        "Ends their sessions. They keep what another role or a team gives them.");
            }

            @Override
            public void replay(RevokeRole p) {
                service.removeGrant(p.userId(), p.roleId(), p.scopeType(), p.scopeId());
            }
        };
    }

    private AppUserEntity user(UUID userId) {
        return users.findById(userId).orElseThrow(() -> new NotFoundException("user", userId));
    }

    private String role(UUID roleId) {
        return words.roleName(roleId);
    }

    private String account(UUID userId) {
        return user(userId).isDisabled() ? "disabled" : "enabled";
    }

    private String factors(UUID userId) {
        List<SessionFacts.Method> enrolled =
                secondFactors.map(f -> f.enrolledMethods(userId)).orElse(List.of());
        return enrolled.isEmpty()
                ? "none"
                : enrolled.stream()
                        .map(method -> method == SessionFacts.Method.WEBAUTHN ? "passkeys" : "authenticator app")
                        .distinct()
                        .sorted()
                        .collect(Collectors.joining(", "));
    }

    enum GrantScope {
        GLOBAL,
        ENVIRONMENT,
        CLUSTER
    }

    record UserInput(
            @Schema(requiredMode = REQUIRED, description = USER_ID)
            UUID userId) {}

    record GrantInput(
            @Schema(requiredMode = REQUIRED, description = USER_ID)
            UUID userId,

            @Schema(requiredMode = REQUIRED, description = "The id of the role.")
            UUID roleId,

            @Schema(requiredMode = REQUIRED, description = "Where they hold it.")
            GrantScope scopeType,

            @Schema(description = "The id of the environment or cluster. Absent for GLOBAL.")
            UUID scopeId) {}

    @Bean
    PublishedOperation<UserInput, DisableUser> publishedUserDisable(UserService service) {
        return new PublishedDeclaration<>(
                DisableUser.class,
                UserInput.class,
                "Disables a user, which ends their sessions and keeps them out.",
                i -> service.planDisable(i.userId()));
    }

    @Bean
    PublishedOperation<UserInput, EnableUser> publishedUserEnable(UserService service) {
        return new PublishedDeclaration<>(
                EnableUser.class,
                UserInput.class,
                "Lets a disabled user sign in again.",
                i -> service.planEnable(i.userId()));
    }

    @Bean
    PublishedOperation<UserInput, UnlockUser> publishedUserUnlock(UserService service) {
        return new PublishedDeclaration<>(
                UnlockUser.class,
                UserInput.class,
                "Lifts the lock that repeated failed sign-ins put on a user.",
                i -> service.planUnlock(i.userId()));
    }

    @Bean
    PublishedOperation<GrantInput, GrantRole> publishedUserGrant(UserService service) {
        return new PublishedDeclaration<>(
                GrantRole.class,
                GrantInput.class,
                "Gives a user a role everywhere, in an environment or on a cluster.",
                i -> {
                    GrantRole grant = service.planGrant(
                            i.userId(),
                            new GrantRequest(i.roleId(), i.scopeType().name(), scopeId(i)));
                    words.requireScope(grant.scopeType(), i.scopeId());
                    return grant;
                });
    }

    @Bean
    PublishedOperation<GrantInput, RevokeRole> publishedUserRevoke(UserService service) {
        return new PublishedDeclaration<>(
                RevokeRole.class,
                GrantInput.class,
                "Takes a role from a user where they hold it, and ends their sessions.",
                i -> {
                    RevokeRole revoke = service.planRevoke(
                            i.userId(), i.roleId(), i.scopeType().name(), scopeId(i));
                    if (!states.held(revoke.userId(), revoke.roleId(), revoke.scopeType(), revoke.scopeId())) {
                        throw new NotFoundException("This user does not hold this role there.");
                    }
                    return revoke;
                });
    }

    private static UUID scopeId(GrantInput input) {
        return input.scopeType() == GrantScope.GLOBAL ? null : input.scopeId();
    }
}
