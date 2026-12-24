package io.github.sudoitir.rahdar.kernel.security.internal;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.core.Counts;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.InputRules;
import io.github.sudoitir.rahdar.kernel.gate.PublishedDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.AccessOperation;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.UserRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.UserViews.RoleRequest;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The gated operations of {@link RoleService}. */
@Configuration(proxyBeanMethods = false)
class RoleOperations {

    private static final String LABEL_PERMISSIONS = "Permissions";
    private static final String PERMISSIONS = "The permissions it holds, such as subscription:read.";
    private static final String REQUIRES_MFA = "Whether password accounts that hold it need a second factor.";
    private static final String TEAM_ROLE = "Whether it can be given to the members of a team.";

    record CreateRole(String name, List<String> permissions, boolean requiresMfa, boolean teamAssignable) {}

    record UpdateRole(
            UUID roleId,
            String name,
            List<String> permissions,
            boolean requiresMfa,
            boolean teamAssignable,
            String seen) {}

    record DeleteRole(UUID roleId, String seen) {}

    private final AccessWords words;
    private final AccessStates states;
    private final UserRoleRepository userRoles;
    private final ApproverAccess approvers;

    RoleOperations(AccessWords words, AccessStates states, UserRoleRepository userRoles, ApproverAccess approvers) {
        this.words = words;
        this.states = states;
        this.userRoles = userRoles;
        this.approvers = approvers;
    }

    @Bean
    GatedOperation<CreateRole> roleCreateOperation(RoleService service) {
        return new AccessOperation<>("role.create", CreateRole.class) {
            @Override
            public Set<Trait> traits(CreateRole p) {
                return access(approvers.grantsApproval(p.permissions()));
            }

            @Override
            public String summary(CreateRole p) {
                return "Create role " + p.name();
            }

            @Override
            public List<DisplayRow> display(CreateRole p) {
                return List.of(
                        DisplayRow.of("Role", p.name()),
                        DisplayRow.of(LABEL_PERMISSIONS, join(p.permissions())),
                        DisplayRow.of("Requires a second factor", yes(p.requiresMfa())),
                        DisplayRow.of("Team role", yes(p.teamAssignable())));
            }

            @Override
            public Effect estimate(CreateRole p) {
                return new Effect(1, "role", etag(p.name()), null);
            }

            @Override
            public void replay(CreateRole p) {
                service.create(new RoleRequest(p.name(), p.permissions(), p.requiresMfa(), p.teamAssignable()));
            }
        };
    }

    @Bean
    GatedOperation<UpdateRole> roleUpdateOperation(RoleService service) {
        return new AccessOperation<>("role.update", UpdateRole.class) {
            @Override
            public Set<Trait> traits(UpdateRole p) {
                return access(approvers.grantsApproval(words.permissions(p.roleId()))
                        || approvers.grantsApproval(p.permissions()));
            }

            @Override
            public String summary(UpdateRole p) {
                return "Change role " + words.roleName(p.roleId());
            }

            @Override
            public List<DisplayRow> display(UpdateRole p) {
                RoleEntity now = words.role(p.roleId());
                List<DisplayRow> rows = new ArrayList<>();
                if (!now.getName().equals(p.name())) {
                    rows.add(new DisplayRow("Role", now.getName(), p.name()));
                }
                rows.addAll(words.permissionRows(words.permissions(p.roleId()), p.permissions()));
                if (now.isRequiresMfa() != p.requiresMfa()) {
                    rows.add(
                            new DisplayRow("Requires a second factor", yes(now.isRequiresMfa()), yes(p.requiresMfa())));
                }
                if (now.isTeamAssignable() != p.teamAssignable()) {
                    rows.add(new DisplayRow("Team role", yes(now.isTeamAssignable()), yes(p.teamAssignable())));
                }
                return rows;
            }

            @Override
            public Effect estimate(UpdateRole p) {
                RoleEntity now = words.role(p.roleId());
                return new Effect(
                        1,
                        "role",
                        states.role(p.roleId()),
                        words.turn(words.permissions(p.roleId()), p.permissions()) + " It has "
                                + Counts.of(userRoles.countByIdRoleId(p.roleId()), "grant", "grants")
                                + " outside teams."
                                + (now.isRequiresMfa() == p.requiresMfa()
                                        ? ""
                                        : " The sessions of everyone who holds it end."));
            }

            @Override
            public void replay(UpdateRole p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<DeleteRole> roleDeleteOperation(RoleService service) {
        return new AccessOperation<>("role.delete", DeleteRole.class) {
            @Override
            public Set<Trait> traits(DeleteRole p) {
                return access(approvers.roleGrantsApproval(p.roleId()));
            }

            @Override
            public String summary(DeleteRole p) {
                return "Delete role " + words.roleName(p.roleId());
            }

            @Override
            public List<DisplayRow> display(DeleteRole p) {
                return List.of(
                        new DisplayRow("Role", words.roleName(p.roleId()), null),
                        new DisplayRow(LABEL_PERMISSIONS, join(words.permissions(p.roleId())), null));
            }

            @Override
            public Effect estimate(DeleteRole p) {
                return new Effect(1, "role", states.role(p.roleId()), null);
            }

            @Override
            public void replay(DeleteRole p) {
                service.replay(p);
            }
        };
    }

    private static String yes(boolean value) {
        return value ? "yes" : "no";
    }

    record RoleCreateInput(
            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = PERMISSIONS)
            List<String> permissions,

            @Schema(description = REQUIRES_MFA) Boolean requiresMfa,

            @Schema(description = TEAM_ROLE) Boolean teamAssignable) {}

    record RoleUpdateInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the role.")
            UUID roleId,

            @Schema(requiredMode = REQUIRED) String name,

            @Schema(requiredMode = REQUIRED, description = PERMISSIONS + " The role keeps no other.")
            List<String> permissions,

            @Schema(requiredMode = REQUIRED, description = REQUIRES_MFA)
            Boolean requiresMfa,

            @Schema(requiredMode = REQUIRED, description = TEAM_ROLE)
            Boolean teamAssignable) {}

    record RoleDeleteInput(
            @Schema(requiredMode = REQUIRED, description = "The id of the role.")
            UUID roleId) {}

    @Bean
    PublishedOperation<RoleCreateInput, CreateRole> publishedRoleCreate(RoleService service, Validator validator) {
        return new PublishedDeclaration<>(
                CreateRole.class,
                RoleCreateInput.class,
                "Creates a role. Nobody holds it until it is granted.",
                i -> service.planCreate(InputRules.checked(
                        validator,
                        new RoleRequest(
                                i.name(),
                                i.permissions(),
                                Boolean.TRUE.equals(i.requiresMfa()),
                                Boolean.TRUE.equals(i.teamAssignable())))));
    }

    @Bean
    PublishedOperation<RoleUpdateInput, UpdateRole> publishedRoleUpdate(RoleService service, Validator validator) {
        return new PublishedDeclaration<>(
                UpdateRole.class,
                RoleUpdateInput.class,
                "Replaces a role's name, permissions and requirements, for everyone who holds it.",
                i -> service.planUpdate(
                        i.roleId(),
                        InputRules.checked(
                                validator,
                                new RoleRequest(i.name(), i.permissions(), i.requiresMfa(), i.teamAssignable()))));
    }

    @Bean
    PublishedOperation<RoleDeleteInput, DeleteRole> publishedRoleDelete(RoleService service) {
        return new PublishedDeclaration<>(
                DeleteRole.class,
                RoleDeleteInput.class,
                "Deletes a role that nobody holds.",
                i -> service.planDelete(i.roleId()));
    }

    private static String join(List<String> permissions) {
        return permissions.isEmpty()
                ? "none"
                : String.join(", ", permissions.stream().sorted().toList());
    }
}
