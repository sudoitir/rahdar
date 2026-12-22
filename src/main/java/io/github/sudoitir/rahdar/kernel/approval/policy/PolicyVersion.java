package io.github.sudoitir.rahdar.kernel.approval.policy;

import java.time.Instant;
import java.util.UUID;

/**
 * One version of a policy, which never changes once it is written. Deleting a policy writes a version too, with {@code
 * deleted} set and what the policy said until then.
 *
 * @param createdBy who made this version, or {@code null} when that account is not known here
 */
public record PolicyVersion(
        UUID policyId,
        int version,
        boolean deleted,
        Instant createdAt,
        UUID createdBy,
        String createdByUsername,
        PolicyDraft policy) {}
