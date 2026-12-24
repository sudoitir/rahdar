package io.github.sudoitir.rahdar.kernel.gate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The approval policies when operations get another name, because the product goes on with what a plugin did: a policy that
 * holds the plugin's operation holds the product's as well, or a second person would disappear unnoticed. Not part of the
 * plugin API.
 */
public interface PolicyOperationTypes {

    /** A policy and the types it gets. The ones it has stay. */
    record Extension(UUID policyId, String policy, List<String> added) {}

    /** @param successors for each operation type what is held as well from then on */
    List<Extension> plan(Map<String, Set<String>> successors);

    /** {@link #plan}, written as new versions in the caller's transaction, which holds access changes still. */
    List<Extension> extend(Map<String, Set<String>> successors, UUID byId, String by);

    /** Whether there is an operation of this type. */
    boolean knows(String type);

    /** The plugin that decides instead of the policies, whose own policies only it can change. */
    Optional<String> decidingPlugin();
}
