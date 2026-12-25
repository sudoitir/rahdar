package io.github.sudoitir.rahdar.kernel.plugin;

/**
 * The extension contract version (ADR-0070). Mirrored by {@code CONTRACT} in
 * {@code web/src/kernel/feature.ts}; bumped only when a contribution type changes
 * incompatibly. A plugin with {@code schemaVersion} 1 has to name exactly this number, so raising it refuses all of those.
 */
public final class Contract {

    public static final int VERSION = 21;

    /**
     * What the plugin API means, which a plugin with {@code schemaVersion} 2 names as {@code api}. Raised when
     * something keeps its shape and changes its meaning, or when a member is taken away on purpose. Whether one plugin still
     * fits is found by comparing its code with this release.
     */
    public static final int API = 1;

    /** The oldest {@link #API} whose plugins still run. */
    public static final int OLDEST_API = 1;

    /** The startup property that enables or disables a feature. */
    public static String enabledProperty(String featureId) {
        return "rahdar.features." + featureId + ".enabled";
    }

    private Contract() {}
}
