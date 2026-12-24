package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.security.ResourcePattern;
import io.github.sudoitir.rahdar.kernel.settings.SettingDef;
import io.github.sudoitir.rahdar.kernel.settings.SettingDef.Kind;
import io.github.sudoitir.rahdar.kernel.settings.SettingsContribution;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.springframework.stereotype.Component;

/** What {@link CreationRules} checks, as an administrator sets it. Nothing is limited by default. */
@Component
class CreationSettings implements SettingsContribution {

    static final String NAME_PATTERNS = "creation.name-patterns";
    static final String LOWER_CASE = "creation.lower-case-names";
    static final String MAX_PARTITIONS = "creation.max-partitions";
    static final String MIN_REPLICATION = "creation.min-replication-factor";
    static final String MAX_RETENTION = "creation.max-retention";
    static final String EXEMPT_ENVIRONMENTS = "creation.exempt-environments";

    private static final String GROUP = "Creation rules";
    private static final String NO_LIMIT = "0";

    @Override
    public String featureId() {
        return "clusters";
    }

    @Override
    public List<SettingDef> settings() {
        return List.of(
                new SettingDef(
                        NAME_PATTERNS,
                        GROUP,
                        "Allowed names",
                        "Comma-separated patterns a new queue, topic, address or exchange must match one of. * is one word between dots, # any number (*.*.# needs two words or more). Empty allows every name.",
                        Kind.LIST,
                        () -> "",
                        null,
                        null,
                        null,
                        value -> entries(value).forEach(ResourcePattern::parse)),
                new SettingDef(
                        LOWER_CASE,
                        GROUP,
                        "Lower-case names only",
                        "A new name may hold only a to z, 0 to 9, dot, dash and underscore.",
                        Kind.BOOLEAN,
                        () -> "false",
                        null),
                new SettingDef(
                        MAX_PARTITIONS,
                        GROUP,
                        "Most partitions of a topic",
                        "Checked when a topic is created and when partitions are added. 0 is no limit.",
                        Kind.INT,
                        () -> NO_LIMIT,
                        null,
                        NO_LIMIT,
                        null),
                new SettingDef(
                        MIN_REPLICATION,
                        GROUP,
                        "Fewest replicas of a topic",
                        "The lowest replication factor a new topic may have. 0 is no limit.",
                        Kind.INT,
                        () -> NO_LIMIT,
                        null,
                        NO_LIMIT,
                        null),
                new SettingDef(
                        MAX_RETENTION,
                        GROUP,
                        "Longest retention of a topic",
                        "The highest retention.ms a topic may be given, now or later. Topics that are only compacted are left alone. Set forever for no limit.",
                        Kind.DURATION,
                        () -> SettingDef.FOREVER,
                        null,
                        null,
                        SettingDef.FOREVER,
                        CreationSettings::requireMillis),
                new SettingDef(
                        EXEMPT_ENVIRONMENTS,
                        GROUP,
                        "Exempt environments",
                        "Comma-separated environment names whose clusters these rules leave alone, such as development.",
                        Kind.LIST,
                        () -> "",
                        null));
    }

    /** Kafka counts retention in whole milliseconds of 64 bits, so a duration outside them cannot be checked. */
    private static void requireMillis(String value) {
        if (SettingDef.FOREVER.equalsIgnoreCase(value.trim())) {
            return;
        }
        long ms;
        try {
            ms = Duration.parse(SettingsService.toIso(value)).toMillis();
        } catch (ArithmeticException _) {
            ms = 0;
        }
        if (ms < 1) {
            throw new IllegalArgumentException(MAX_RETENTION + " must be between 1ms and 106751991167d, or forever");
        }
    }

    static List<String> entries(String value) {
        return value == null
                ? List.of()
                : Arrays.stream(value.split(","))
                        .map(String::trim)
                        .filter(entry -> !entry.isEmpty())
                        .toList();
    }
}
