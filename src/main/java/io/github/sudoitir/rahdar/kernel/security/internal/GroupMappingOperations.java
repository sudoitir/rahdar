package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.AccessOperation;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The gated operations of {@link GroupMappingService}. */
@Configuration(proxyBeanMethods = false)
class GroupMappingOperations {

    private static final String LABEL_PROVIDER = "Identity provider";

    record CreateMapping(
            String providerId, String groupName, UUID roleId, String scopeType, UUID scopeId, String seen) {}

    record DeleteMapping(String providerId, UUID mappingId, String seen) {}

    /** A {@code null} role clears the default. */
    record SetDefaultRole(String providerId, UUID roleId, String seen) {}

    private final AccessWords words;
    private final GroupMappingRepository mappings;
    private final AccessStates states;
    private final ApproverAccess approvers;

    GroupMappingOperations(
            AccessWords words, GroupMappingRepository mappings, AccessStates states, ApproverAccess approvers) {
        this.words = words;
        this.mappings = mappings;
        this.states = states;
        this.approvers = approvers;
    }

    @Bean
    GatedOperation<CreateMapping> groupMappingCreateOperation(GroupMappingService service) {
        return new AccessOperation<>("group-mapping.create", CreateMapping.class) {
            @Override
            public Set<Trait> traits(CreateMapping p) {
                return access(approvers.roleGrantsApproval(p.roleId()));
            }

            @Override
            public String summary(CreateMapping p) {
                return "Map group " + p.groupName() + " of " + p.providerId() + " to role " + role(p.roleId());
            }

            @Override
            public List<DisplayRow> display(CreateMapping p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of(LABEL_PROVIDER, p.providerId()));
                rows.add(DisplayRow.of("Group", p.groupName()));
                rows.add(DisplayRow.of("Role", role(p.roleId())));
                rows.add(DisplayRow.of("Scope", words.scope(p.scopeType(), p.scopeId())));
                rows.addAll(words.permissionRows(List.of(), words.permissions(p.roleId())));
                return rows;
            }

            @Override
            public Effect estimate(CreateMapping p) {
                return new Effect(
                        1,
                        "mapping",
                        etag(
                                p.providerId(),
                                p.groupName(),
                                p.roleId(),
                                p.scopeType(),
                                p.scopeId(),
                                states.role(p.roleId())),
                        "Everyone in the group gets it when they next sign in.");
            }

            @Override
            public void replay(CreateMapping p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<DeleteMapping> groupMappingDeleteOperation(GroupMappingService service) {
        return new AccessOperation<>("group-mapping.delete", DeleteMapping.class) {
            @Override
            public Set<Trait> traits(DeleteMapping p) {
                return access(approvers.roleGrantsApproval(mapping(p).getRoleId()));
            }

            @Override
            public String summary(DeleteMapping p) {
                GroupMappingEntity mapping = mapping(p);
                return "Remove the mapping of group " + mapping.getGroupName() + " of " + p.providerId();
            }

            @Override
            public List<DisplayRow> display(DeleteMapping p) {
                GroupMappingEntity mapping = mapping(p);
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of(LABEL_PROVIDER, p.providerId()));
                rows.add(DisplayRow.of("Group", mapping.getGroupName()));
                rows.add(new DisplayRow("Role", role(mapping.getRoleId()), null));
                rows.add(DisplayRow.of("Scope", words.scope(mapping.getScopeType(), mapping.getScopeId())));
                rows.addAll(words.permissionRows(words.permissions(mapping.getRoleId()), List.of()));
                return rows;
            }

            @Override
            public Effect estimate(DeleteMapping p) {
                return new Effect(1, "mapping", states.mapping(p.providerId(), p.mappingId()), null);
            }

            @Override
            public void replay(DeleteMapping p) {
                service.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<SetDefaultRole> defaultRoleSetOperation(GroupMappingService service) {
        return new AccessOperation<>("default-role.set", SetDefaultRole.class) {
            @Override
            public Set<Trait> traits(SetDefaultRole p) {
                return access(approvers.roleGrantsApproval(p.roleId())
                        || approvers.roleGrantsApproval(states.currentDefault(p.providerId())));
            }

            @Override
            public String summary(SetDefaultRole p) {
                return p.roleId() == null
                        ? "Clear the default role of " + p.providerId()
                        : "Set the default role of " + p.providerId() + " to " + role(p.roleId());
            }

            @Override
            public List<DisplayRow> display(SetDefaultRole p) {
                UUID now = states.currentDefault(p.providerId());
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of(LABEL_PROVIDER, p.providerId()));
                ChangedRows.add(
                        rows,
                        "Default role",
                        now == null ? null : role(now),
                        p.roleId() == null ? null : role(p.roleId()));
                rows.addAll(words.permissionRows(words.permissions(now), words.permissions(p.roleId())));
                return rows;
            }

            @Override
            public Effect estimate(SetDefaultRole p) {
                return new Effect(1, "default role", states.defaultRole(p.providerId(), p.roleId()), null);
            }

            @Override
            public void replay(SetDefaultRole p) {
                service.replay(p);
            }
        };
    }

    private GroupMappingEntity mapping(DeleteMapping p) {
        return mappings.findByIdAndProviderId(p.mappingId(), p.providerId())
                .orElseThrow(() -> new NotFoundException("group mapping", p.mappingId()));
    }

    private String role(UUID roleId) {
        return words.roleName(roleId);
    }
}
