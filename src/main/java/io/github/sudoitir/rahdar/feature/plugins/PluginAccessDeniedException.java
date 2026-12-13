package io.github.sudoitir.rahdar.feature.plugins;

import io.github.sudoitir.rahdar.kernel.core.ProblemType;

/**
 * A plugin action the caller may not take, with the reason as a problem type (ADR-0103):
 * {@code plugin-install-interactive-only}, {@code plugin-installer-required},
 * {@code plugin-upload-disabled} or {@code plugin-upload-rate-limited}.
 */
public class PluginAccessDeniedException extends RuntimeException {

    private final transient ProblemType type;

    public PluginAccessDeniedException(ProblemType type, String message) {
        super(message);
        this.type = type;
    }

    public ProblemType type() {
        return type;
    }
}
