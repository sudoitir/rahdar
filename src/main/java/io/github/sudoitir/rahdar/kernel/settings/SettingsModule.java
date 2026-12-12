package io.github.sudoitir.rahdar.kernel.settings;

import io.github.sudoitir.rahdar.kernel.plugin.FeatureDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.McpToolDef;
import io.github.sudoitir.rahdar.kernel.plugin.PermissionDef;
import io.github.sudoitir.rahdar.kernel.security.SettingsPermissions;
import java.util.List;

/** Runtime operational settings and deploy-time properties. Module descriptor (ADR-0070). */
public final class SettingsModule {

    public static final FeatureDescriptor DESCRIPTOR = FeatureDescriptor.builder()
            .id("settings")
            .title("Settings")
            .kind(FeatureDescriptor.Kind.KERNEL)
            .required(true)
            .settingKey(UpdateCheckSettings.CHECK_FOR_RELEASES)
            .permission(PermissionDef.global(SettingsPermissions.SETTINGS_READ, "View operational settings"))
            .permission(PermissionDef.cluster(
                    SettingsPermissions.SETTINGS_WRITE, "Change operational settings and rotate credentials"))
            .mcpTool(new McpToolDef(
                    "rahdar_setting",
                    McpToolDef.Posture.MUTATE,
                    "Read or change an operational setting: scrape cadence, rate limit, retention, bulk cap.",
                    List.of(
                            McpToolDef.Param.values("op", List.of("get", "set"), "Default get."),
                            McpToolDef.Param.note("key", "Omit on get for every setting."))))
            .build();

    private SettingsModule() {}
}
