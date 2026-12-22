package io.github.sudoitir.rahdar.kernel.approval.policy;

import java.time.Duration;
import java.util.Collection;

/** What a request has to meet: the strictest of the policies that held it. */
public record EffectiveRule(int ttlSeconds, int tolerancePct, boolean mfaRequired) {

    /** For a change that could weaken the gate and that no policy covers: a day, no tolerance, no second factor. */
    static final EffectiveRule INTEGRITY =
            new EffectiveRule((int) Duration.ofDays(1).toSeconds(), 0, false);

    static EffectiveRule of(PolicyVersion version) {
        PolicyDraft policy = version.policy();
        return new EffectiveRule(policy.ttlSeconds(), policy.tolerancePct(), policy.mfaRequired());
    }

    /** The shortest wait, the lowest tolerance, and a second factor when any of them asks for one. */
    static EffectiveRule strictest(Collection<EffectiveRule> rules) {
        return rules.stream()
                .reduce((a, b) -> new EffectiveRule(
                        Math.min(a.ttlSeconds(), b.ttlSeconds()),
                        Math.min(a.tolerancePct(), b.tolerancePct()),
                        a.mfaRequired() || b.mfaRequired()))
                .orElseThrow(() -> new IllegalArgumentException("There is no rule to combine."));
    }

    /** The most a change may affect when it runs, when {@code approved} is what was approved; rounded up. */
    long limit(long approved) {
        return Math.addExact(approved, Math.ceilDiv(Math.multiplyExact(approved, (long) tolerancePct), 100L));
    }
}
