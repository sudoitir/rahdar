package io.github.sudoitir.rahdar.kernel.approval.policy;

import java.util.List;

/**
 * What the policies that held a request ask of it, for whoever reads or decides it.
 *
 * @param policies the versions that held it; one with the id {@code integrity} is the built-in rule for changes that
 *     could weaken the gate
 */
public record PolicyFacts(int ttlSeconds, int tolerancePct, boolean mfaRequired, List<HeldBy> policies) {

    /** One policy version. A later version does not change what the request needs. */
    public record HeldBy(String id, int version, String name) {}
}
