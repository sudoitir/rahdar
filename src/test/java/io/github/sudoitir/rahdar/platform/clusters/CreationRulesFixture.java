package io.github.sudoitir.rahdar.platform.clusters;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules.Rules;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

/** Creation rules for a test of what applies them. */
public final class CreationRulesFixture {

    private CreationRulesFixture() {}

    public static CreationRules none() {
        return of(Rules.NONE);
    }

    public static CreationRules of(Rules rules, CreationLimits... limits) {
        return of(settings(rules, ""), mock(ClusterEnvironmentIndex.class), limits);
    }

    static CreationRules of(SettingsService settings, ClusterEnvironmentIndex environments, CreationLimits... limits) {
        return new CreationRules(settings, environments, mock(ClusterAccessGuard.class), List.of(limits));
    }

    static SettingsService settings(Rules rules, String exempt) {
        SettingsService settings = mock(SettingsService.class);
        when(settings.value(CreationSettings.NAME_PATTERNS)).thenReturn(String.join(", ", rules.namePatterns()));
        when(settings.bool(CreationSettings.LOWER_CASE)).thenReturn(rules.lowerCase());
        when(settings.intValue(CreationSettings.MAX_PARTITIONS)).thenReturn(orZero(rules.maxPartitions()));
        when(settings.intValue(CreationSettings.MIN_REPLICATION)).thenReturn(orZero(rules.minReplicationFactor()));
        Long retention = rules.maxRetentionMs();
        when(settings.value(CreationSettings.MAX_RETENTION))
                .thenReturn(retention == null ? "forever" : retention + "ms");
        when(settings.duration(CreationSettings.MAX_RETENTION))
                .thenReturn(retention == null ? null : Duration.ofMillis(retention));
        when(settings.value(CreationSettings.EXEMPT_ENVIRONMENTS)).thenReturn(exempt);
        return settings;
    }

    static ClusterEnvironmentIndex inEnvironment(String name) {
        ClusterEnvironmentIndex environments = mock(ClusterEnvironmentIndex.class);
        UUID id = UUID.randomUUID();
        when(environments.environmentOf(any())).thenReturn(id);
        when(environments.environmentName(id)).thenReturn(name);
        return environments;
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }
}
