package io.github.sudoitir.rahdar.kernel.security;

import java.util.UUID;

/**
 * Somebody saved the permissions of a role, inside the transaction that does it. What the role holds now is their choice,
 * whatever gave it one of them before.
 */
public record RolePermissionsEdited(UUID roleId) {}
