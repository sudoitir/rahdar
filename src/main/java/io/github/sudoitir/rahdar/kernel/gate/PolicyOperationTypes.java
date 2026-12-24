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

    /**
     * A policy that holds one of the operations.
     *
     * @param added the types it gets besides the ones it has; empty when it holds the new ones already
     * @param traits of which a change needs one for the policy to hold it; empty when it holds any
     */
    record Extension(UUID policyId, String policy, List<String> added, List<Trait> traits) {}

    /**
     * Every policy that gets a type, or that may not hold the new operations because it asks for a trait.
     *
     * @param successors for each operation type what is held as well from then on
     */
    List<Extension> plan(Map<String, Set<String>> successors);

    /** {@link #plan}, written as new versions in the caller's transaction, which holds access changes still. */
    List<Extension> extend(Map<String, Set<String>> successors, UUID byId, String by);

    /** Whether there is an operation of this type. */
    boolean knows(String type);

    /** The plugin that decides instead of the policies, whose own policies only it can change. */
    Optional<String> decidingPlugin();
}
