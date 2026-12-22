package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationInfo;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/** Policies for the tests. */
final class Policies {

    private Policies() {}

    static PolicyDraft draft(String name, String... types) {
        return new PolicyDraft(name, List.of(types), List.of(), List.of(), List.of(), 0, 3600, 0, false);
    }

    static PolicyDraft withTraits(PolicyDraft d, Trait... traits) {
        return new PolicyDraft(
                d.name(),
                d.types(),
                List.of(traits),
                d.environmentIds(),
                d.clusterIds(),
                d.minCount(),
                d.ttlSeconds(),
                d.tolerancePct(),
                d.mfaRequired());
    }

    static PolicyDraft withPlaces(PolicyDraft d, List<UUID> environments, List<UUID> clusters) {
        return new PolicyDraft(
                d.name(),
                d.types(),
                d.traits(),
                environments,
                clusters,
                d.minCount(),
                d.ttlSeconds(),
                d.tolerancePct(),
                d.mfaRequired());
    }

    static PolicyDraft withRule(PolicyDraft d, long minCount, int ttlSeconds, int tolerancePct, boolean mfaRequired) {
        return new PolicyDraft(
                d.name(),
                d.types(),
                d.traits(),
                d.environmentIds(),
                d.clusterIds(),
                minCount,
                ttlSeconds,
                tolerancePct,
                mfaRequired);
    }

    /** A validator that knows these types. */
    static PolicyValidator validator(String... types) {
        return new PolicyValidator(() -> Stream.of(types)
                .map(type -> new GatedOperationInfo(type, 1, ExecutionMode.ON_APPROVAL))
                .toList());
    }

    static PolicyVersion version(PolicyDraft policy) {
        return version(UUID.randomUUID(), 1, policy);
    }

    static PolicyVersion version(UUID id, int version, PolicyDraft policy) {
        return new PolicyVersion(id, version, false, Instant.EPOCH, null, "alice", policy);
    }
}
