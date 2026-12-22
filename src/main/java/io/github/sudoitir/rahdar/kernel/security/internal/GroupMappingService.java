package io.github.sudoitir.rahdar.kernel.security.internal;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.AccessChanges;
import io.github.sudoitir.rahdar.kernel.security.AdministrationAudit;
import io.github.sudoitir.rahdar.kernel.security.ScopeIds;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.DefaultRoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.DefaultRoleRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.GroupMappingRepository;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleEntity;
import io.github.sudoitir.rahdar.kernel.security.internal.persistence.RoleRepository;
import io.github.sudoitir.rahdar.kernel.security.web.GroupMappingViews.GroupMappingRequest;
import io.github.sudoitir.rahdar.kernel.security.web.GroupMappingViews.GroupMappingView;
import io.github.sudoitir.rahdar.kernel.security.web.GroupMappingViews.GroupMappingsView;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Group mappings and default roles for external identity providers (ADR-0073). Every call needs
 * {@code user:admin}. The local provider has no groups, and an unknown provider is not found.
 */
@Service
@RequiredArgsConstructor
public class GroupMappingService {

    private final GroupMappingRepository mappings;
    private final DefaultRoleRepository defaultRoles;
    private final RoleRepository roles;
    private final IdentityProviderCatalog providers;
    private final AccessChanges accessChanges;
    private final AdministrationAudit audit;
    private final OperationGate gate;
    private final GatedWrites writes;
    private final AccessStates states;

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    @Transactional(readOnly = true)
    public GroupMappingsView list(String providerId) {
        requireExternal(providerId);
        return view(providerId);
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public GroupMappingView create(String providerId, GroupMappingRequest request) {
        requireExternal(providerId);
        return gatedCreate(new GroupMappingOperations.CreateMapping(
                providerId,
                request.groupName(),
                request.roleId(),
                request.scopeType(),
                ScopeIds.of(request.scopeType(), request.scopeId()),
                states.role(request.roleId())));
    }

    /** Maps the group to the role as it was when it was asked for. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public void replay(GroupMappingOperations.CreateMapping p) {
        gatedCreate(p);
    }

    @Gated("group-mapping.create")
    private GroupMappingView gatedCreate(GroupMappingOperations.CreateMapping p) {
        return gate.run(Operation.of(p), writes.inTx(p.seen(), () -> states.role(p.roleId()), () -> createNow(p)));
    }

    private GroupMappingView createNow(GroupMappingOperations.CreateMapping p) {
        requireExternal(p.providerId());
        requireRole(p.roleId());
        GroupMappingEntity saved = mappings.save(
                new GroupMappingEntity(p.providerId(), p.groupName(), p.roleId(), p.scopeType(), p.scopeId()));
        audited("GROUP_MAPPING_CREATE", p.providerId(), saved);
        accessChanges.changed();
        return toView(saved);
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public void delete(String providerId, UUID mappingId) {
        requireMapping(providerId, mappingId);
        gatedDelete(
                new GroupMappingOperations.DeleteMapping(providerId, mappingId, states.mapping(providerId, mappingId)));
    }

    /** Deletes the mapping as it was when it was asked for. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public void replay(GroupMappingOperations.DeleteMapping p) {
        gatedDelete(p);
    }

    @Gated("group-mapping.delete")
    private void gatedDelete(GroupMappingOperations.DeleteMapping p) {
        gate.run(
                Operation.of(p),
                writes.inTxVoid(
                        p.seen(),
                        () -> states.mapping(p.providerId(), p.mappingId()),
                        () -> deleteNow(p.providerId(), p.mappingId())));
    }

    private void deleteNow(String providerId, UUID mappingId) {
        GroupMappingEntity mapping = requireMapping(providerId, mappingId);
        mappings.delete(mapping);
        audited("GROUP_MAPPING_DELETE", providerId, mapping);
        accessChanges.changed();
    }

    private void audited(String action, String providerId, GroupMappingEntity mapping) {
        audit.changed(
                action,
                "group-mapping",
                mapping.getGroupName(),
                Map.of(
                        "provider",
                        providerId,
                        "role",
                        roleName(mapping.getRoleId()),
                        "scopeType",
                        mapping.getScopeType(),
                        "scopeId",
                        mapping.getScopeId()));
    }

    private GroupMappingEntity requireMapping(String providerId, UUID mappingId) {
        requireExternal(providerId);
        return mappings.findByIdAndProviderId(mappingId, providerId)
                .orElseThrow(() -> new NotFoundException("group mapping", mappingId));
    }

    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public GroupMappingsView setDefaultRole(String providerId, UUID roleId) {
        requireExternal(providerId);
        if (roleId != null) {
            requireRole(roleId);
        }
        return gatedSetDefaultRole(
                new GroupMappingOperations.SetDefaultRole(providerId, roleId, states.defaultRole(providerId, roleId)));
    }

    /** Sets the default role in place of the one there was when it was asked for. */
    @PreAuthorize("@perm.can(T(io.github.sudoitir.rahdar.kernel.security.Permissions).USER_ADMIN)")
    public void replay(GroupMappingOperations.SetDefaultRole p) {
        gatedSetDefaultRole(p);
    }

    @Gated("default-role.set")
    private GroupMappingsView gatedSetDefaultRole(GroupMappingOperations.SetDefaultRole p) {
        return gate.run(
                Operation.of(p),
                writes.inTx(
                        p.seen(),
                        () -> states.defaultRole(p.providerId(), p.roleId()),
                        () -> setDefaultRoleNow(p.providerId(), p.roleId())));
    }

    private GroupMappingsView setDefaultRoleNow(String providerId, UUID roleId) {
        requireExternal(providerId);
        if (roleId == null) {
            defaultRoles.deleteById(providerId);
        } else {
            requireRole(roleId);
            defaultRoles.save(new DefaultRoleEntity(providerId, roleId));
        }
        audit.changed(
                "DEFAULT_ROLE_SET",
                "identity-provider",
                providerId,
                Map.of("role", roleId == null ? "none" : roleName(roleId)));
        accessChanges.changed();
        return view(providerId);
    }

    private GroupMappingsView view(String providerId) {
        return new GroupMappingsView(
                defaultRoles
                        .findById(providerId)
                        .map(DefaultRoleEntity::getRoleId)
                        .orElse(null),
                mappings.findByProviderIdOrderByGroupNameAsc(providerId).stream()
                        .map(this::toView)
                        .toList());
    }

    private void requireExternal(String providerId) {
        boolean known = !LoginService.DEFAULT_PROVIDER.equals(providerId)
                && providers.providers().stream().anyMatch(p -> p.id().equals(providerId));
        if (!known) {
            throw new NotFoundException("identity provider", providerId);
        }
    }

    private void requireRole(UUID roleId) {
        roles.findById(roleId).orElseThrow(() -> new NotFoundException("role", roleId));
    }

    private GroupMappingView toView(GroupMappingEntity m) {
        return new GroupMappingView(
                m.getId(), m.getGroupName(), m.getRoleId(), roleName(m.getRoleId()), m.getScopeType(), m.getScopeId());
    }

    private String roleName(UUID roleId) {
        return roles.findById(roleId).map(RoleEntity::getName).orElse("?");
    }
}
