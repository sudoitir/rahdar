package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ResourcePattern;
import io.github.sudoitir.rahdar.kernel.settings.SettingDef;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.clusters.CreationRefusedException.Violation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The naming rules and limits an administrator sets for what people create on the brokers. They are checked before the
 * broker is asked, in the preview, in the change and again when an approved change runs, and they hold for everyone.
 * What Rahdar creates for itself (capture taps, staging queues) is not checked.
 */
@Component
@RequiredArgsConstructor
public class CreationRules {

    private static final Pattern LOWER_CASE = Pattern.compile("[a-z0-9._-]+");

    private final SettingsService settings;
    private final ClusterEnvironmentIndex environments;
    private final ClusterAccessGuard access;
    private final List<CreationLimits> limits;

    /** The rules of one cluster. A limit that is not set is null. */
    @Schema(name = "CreationRules")
    public record Rules(
            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Patterns a new name must match one of; empty when every name is allowed.")
            List<String> namePatterns,

            @Schema(
                    requiredMode = Schema.RequiredMode.REQUIRED,
                    description = "Whether a new name may hold only a to z, 0 to 9, dot, dash and underscore.")
            boolean lowerCase,

            @Schema(nullable = true) Integer maxPartitions,
            @Schema(nullable = true) Integer minReplicationFactor,

            @Schema(nullable = true, description = "The longest retention of a topic, in milliseconds.")
            Long maxRetentionMs) {

        public static final Rules NONE = new Rules(List.of(), false, null, null, null);
    }

    /** The rules of a cluster, for a form to show, for anyone who may see the cluster. */
    public Rules shown(UUID clusterId) {
        access.requireVisible(clusterId);
        return of(clusterId);
    }

    /** The rules that hold on a cluster: none in an exempt environment. */
    public Rules of(UUID clusterId) {
        if (exempt(clusterId)) {
            return Rules.NONE;
        }
        String retention = settings.value(CreationSettings.MAX_RETENTION).trim();
        return new Rules(
                CreationSettings.entries(settings.value(CreationSettings.NAME_PATTERNS)),
                settings.bool(CreationSettings.LOWER_CASE),
                limit(CreationSettings.MAX_PARTITIONS),
                limit(CreationSettings.MIN_REPLICATION),
                SettingDef.FOREVER.equalsIgnoreCase(retention)
                        ? null
                        : settings.duration(CreationSettings.MAX_RETENTION).toMillis());
    }

    /** Refuses creating {@code id} with these attributes when its name or a property breaks a rule. */
    public void require(UUID clusterId, ResourceId id, Attributes attributes) {
        refuse(violations(of(clusterId), id, attributes));
    }

    /** What creating {@code id} with these attributes breaks of rules that were read already. */
    public List<Violation> violations(Rules rules, ResourceId id, Attributes attributes) {
        List<Violation> found = new ArrayList<>(nameViolations("name", id.name(), rules));
        limits.forEach(system -> found.addAll(system.violations(id, attributes, rules)));
        return found;
    }

    /** Refuses a new name that breaks a rule; {@code field} is the request's field that holds it. */
    public void requireName(UUID clusterId, String field, String name) {
        refuse(nameViolations(field, name, of(clusterId)));
    }

    /** Whether the rules allow {@code name} on the cluster. */
    public boolean allowsName(UUID clusterId, String name) {
        return nameViolations("name", name, of(clusterId)).isEmpty();
    }

    public static void refuse(List<Violation> violations) {
        if (!violations.isEmpty()) {
            throw new CreationRefusedException(violations);
        }
    }

    private static List<Violation> nameViolations(String field, String name, Rules rules) {
        List<Violation> found = new ArrayList<>();
        if (rules.lowerCase() && !LOWER_CASE.matcher(name).matches()) {
            found.add(new Violation(
                    field, "New names use only a to z, 0 to 9, dot, dash and underscore; '" + name + "' does not."));
        }
        List<String> patterns = rules.namePatterns();
        if (!patterns.isEmpty()
                && patterns.stream().noneMatch(p -> ResourcePattern.parse(p).matches(name))) {
            found.add(new Violation(
                    field, "New names must match " + String.join(" or ", patterns) + "; '" + name + "' does not."));
        }
        return found;
    }

    private boolean exempt(UUID clusterId) {
        List<String> exempt = CreationSettings.entries(settings.value(CreationSettings.EXEMPT_ENVIRONMENTS));
        if (exempt.isEmpty()) {
            return false;
        }
        UUID environment = environments.environmentOf(clusterId);
        String name = environment == null ? null : environments.environmentName(environment);
        return name != null && exempt.stream().anyMatch(name::equalsIgnoreCase);
    }

    private Integer limit(String key) {
        int value = settings.intValue(key);
        return value == 0 ? null : value;
    }
}
