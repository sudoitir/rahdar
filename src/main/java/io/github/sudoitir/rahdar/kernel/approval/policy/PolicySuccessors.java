package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationCatalogue;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationInfo;
import io.github.sudoitir.rahdar.kernel.gate.PolicyOperationTypes;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Adds the new names of operations to the policies that hold them by their old ones. */
@Component
@RequiredArgsConstructor
@Slf4j
class PolicySuccessors implements PolicyOperationTypes {

    private final ApprovalPolicyStore store;
    private final ApprovalProviderRegistry providers;
    private final GatedOperationCatalogue catalogue;

    @Override
    public List<Extension> plan(Map<String, Set<String>> successors) {
        return store.current().stream()
                .filter(policy -> successors.keySet().stream().anyMatch(type -> names(policy.policy(), type)))
                .map(policy -> new Extension(
                        policy.policyId(),
                        policy.policy().name(),
                        added(policy.policy(), successors),
                        policy.policy().traits()))
                .filter(extension ->
                        !extension.added().isEmpty() || !extension.traits().isEmpty())
                .toList();
    }

    /** A policy without types names any type. */
    private static boolean names(PolicyDraft policy, String type) {
        return policy.types().isEmpty() || holds(policy, type);
    }

    /** A policy without types holds any type already. */
    private static List<String> added(PolicyDraft policy, Map<String, Set<String>> successors) {
        return successors.entrySet().stream()
                .filter(successor -> holds(policy, successor.getKey()))
                .flatMap(successor -> successor.getValue().stream())
                .filter(type -> !holds(policy, type))
                .distinct()
                .sorted()
                .toList();
    }

    private static boolean holds(PolicyDraft policy, String type) {
        return policy.types().stream().anyMatch(pattern -> PolicyMatcher.typeMatches(pattern, type));
    }

    @Override
    public List<Extension> extend(Map<String, Set<String>> successors, UUID byId, String by) {
        List<Extension> planned = plan(successors);
        for (Extension extension : planned) {
            if (extension.added().isEmpty()) {
                continue;
            }
            PolicyVersion now = store.current(extension.policyId()).orElseThrow();
            PolicyDraft policy = now.policy();
            List<String> types = new ArrayList<>(policy.types());
            types.addAll(extension.added());
            store.add(
                    now.policyId(),
                    now.version() + 1,
                    false,
                    new PolicyDraft(
                            policy.name(),
                            types,
                            policy.traits(),
                            policy.environmentIds(),
                            policy.clusterIds(),
                            policy.minCount(),
                            policy.ttlSeconds(),
                            policy.tolerancePct(),
                            policy.mfaRequired()),
                    byId,
                    by);
            log.info("approval-policies extended policy={} types={}", now.policyId(), extension.added());
        }
        return planned;
    }

    @Override
    public boolean knows(String type) {
        return catalogue.list().stream().map(GatedOperationInfo::type).anyMatch(type::equals);
    }

    @Override
    public Optional<String> decidingPlugin() {
        return providers.armed().filter(armed -> !armed.builtIn()).map(ApprovalProviderRegistry.Armed::id);
    }
}
