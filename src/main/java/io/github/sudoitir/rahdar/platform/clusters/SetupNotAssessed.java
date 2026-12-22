package io.github.sudoitir.rahdar.platform.clusters;

/**
 * A rule the review could not evaluate for a subject, and why — stated so that the absence of a
 * finding is never read as a pass.
 */
public record SetupNotAssessed(String code, String subject, String reason) {}
