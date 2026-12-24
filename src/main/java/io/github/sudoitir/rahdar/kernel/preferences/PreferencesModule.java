package io.github.sudoitir.rahdar.kernel.preferences;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;

/** An account's preferences. Module descriptor (ADR-0070). */
public final class PreferencesModule {

    public static final String ID = "preferences";

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id(ID)
            .title("Preferences")
            .kind(FeatureDescriptor.Kind.KERNEL)
            .required(true)
            .apiPrefix("/api/v1/me/preferences")
            .build();

    private PreferencesModule() {}
}
