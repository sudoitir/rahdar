package io.github.sudoitir.rahdar.kernel.approval.policy;

/** A field of a policy that is not acceptable, and why. */
public record PolicyViolation(String field, String message) {}
