package io.github.sudoitir.rahdar.platform.pluginclusters;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.ClusterKind;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.Field;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** What the API says about the clusters whose kind a plugin adds. */
public final class PluginClusterViews {

    /**
     * Whether the plugin can look after its clusters now. {@code DISABLED} and {@code MISSING} are an administrator's doing,
     * {@code FAILED} needs one, and {@code STARTING} passes.
     */
    public enum PluginState {
        RUNNING,
        STARTING,
        DISABLED,
        FAILED,
        MISSING,
        /** It runs, and is older than the one that saved the cluster. */
        TOO_OLD
    }

    /** The field is shown while an earlier one has this value. */
    public record PluginClusterShownWhen(
            @Schema(requiredMode = REQUIRED) String field,

            @Schema(requiredMode = REQUIRED, description = "A text, a number or a boolean.")
            Object value) {}

    public record PluginClusterChoice(
            @Schema(requiredMode = REQUIRED) String value,
            @Schema(requiredMode = REQUIRED) String label) {}

    /** One value an operator enters. A secret goes under {@code secrets}, any other under {@code config}. */
    public record PluginClusterFieldView(
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) String label,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {
                        "text",
                        "textarea",
                        "url",
                        "hosts",
                        "number",
                        "boolean",
                        "select",
                        "duration",
                        "json"
                    })
            String type,

            @Schema(requiredMode = REQUIRED) boolean required,
            @Schema(requiredMode = REQUIRED) boolean secret,
            @Schema(requiredMode = REQUIRED) List<PluginClusterChoice> options,
            // Not "nullable": of a value of any type that leaves the type null alone.
            @Schema(description = "A text, a number or a boolean; null when the field starts empty.")
            Object defaultValue,

            @Schema(nullable = true) String help,
            @Schema(nullable = true) PluginClusterShownWhen showWhen) {}

    /** A sign-in the kind takes, with its fields. */
    public record PluginClusterSignInView(
            @Schema(requiredMode = REQUIRED) String type,
            @Schema(requiredMode = REQUIRED) List<PluginClusterFieldView> fields) {}

    /** @param registration who draws the form: {@code fields} Rahdar, {@code form} the plugin in Rahdar's page, {@code plugin} its own page */
    public record PluginClusterKindView(
            @Schema(requiredMode = REQUIRED) String kind,
            @Schema(requiredMode = REQUIRED) String pluginId,
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(nullable = true) String labelPlural,
            @Schema(nullable = true) String description,

            @Schema(
                    requiredMode = REQUIRED,
                    allowableValues = {"fields", "form", "plugin"})
            String registration,

            @Schema(requiredMode = REQUIRED) boolean tls,
            @Schema(requiredMode = REQUIRED) List<PluginClusterSignInView> auth,
            @Schema(requiredMode = REQUIRED) List<PluginClusterFieldView> fields) {}

    public record PluginClusterFactView(
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(requiredMode = REQUIRED) String value) {}

    /** @param health null while it was never looked at */
    public record PluginClusterSummary(
            @Schema(requiredMode = REQUIRED) UUID id,
            @Schema(requiredMode = REQUIRED) String name,
            @Schema(nullable = true) String description,
            @Schema(requiredMode = REQUIRED) String kind,
            @Schema(requiredMode = REQUIRED) String kindLabel,
            @Schema(requiredMode = REQUIRED) String pluginId,
            @Schema(requiredMode = REQUIRED) PluginState pluginState,
            @Schema(nullable = true) UUID environmentId,
            @Schema(nullable = true) ClusterStatus.Health health,
            @Schema(nullable = true) String cause,
            @Schema(nullable = true) String version,
            @Schema(nullable = true) Instant observedAt,
            @Schema(nullable = true) Instant lastOkAt,
            @Schema(requiredMode = REQUIRED) Instant updatedAt) {}

    /** @param secretsSet the names of the secret fields that have a value; null when they cannot be read */
    public record PluginClusterDetail(
            @Schema(requiredMode = REQUIRED) PluginClusterSummary summary,
            @Schema(requiredMode = REQUIRED) long revision,
            @Schema(requiredMode = REQUIRED) String authType,
            @Schema(requiredMode = REQUIRED) Map<String, Object> config,
            @Schema(nullable = true) List<String> secretsSet,
            @Schema(nullable = true) String certificate,
            @Schema(requiredMode = REQUIRED) List<PluginClusterFactView> facts,
            @Schema(nullable = true) Double checkMillis,
            @Schema(nullable = true) Instant healthChangedAt,
            @Schema(requiredMode = REQUIRED) Instant createdAt) {}

    /** What a check found. Nothing was saved. */
    public record PluginClusterCheck(
            @Schema(requiredMode = REQUIRED) boolean passed,

            @Schema(nullable = true, description = "Why it did not pass, for a program.")
            String reason,

            @Schema(nullable = true) String message,
            @Schema(nullable = true) ClusterStatus.Health health,
            @Schema(nullable = true) String version,
            @Schema(requiredMode = REQUIRED) List<PluginClusterFactView> facts) {}

    /** What removing the cluster takes with it. */
    public record PluginClusterRemoval(
            @Schema(requiredMode = REQUIRED) long roleGrants,
            @Schema(requiredMode = REQUIRED) long tokenGrants,
            @Schema(requiredMode = REQUIRED) long alertRules) {}

    private PluginClusterViews() {}

    static PluginClusterKindView kind(String pluginId, ClusterKind kind) {
        return new PluginClusterKindView(
                kind.id(),
                pluginId,
                kind.label(),
                kind.labelPlural(),
                kind.description(),
                kind.registration(),
                kind.tls(),
                kind.auth().stream()
                        .map(type -> new PluginClusterSignInView(type, fields(SignIn.fields(type))))
                        .toList(),
                fields(kind.fields()));
    }

    private static List<PluginClusterFieldView> fields(List<Field> fields) {
        return fields.stream()
                .map(f -> new PluginClusterFieldView(
                        f.name(),
                        f.label(),
                        f.type(),
                        f.required(),
                        f.secret(),
                        f.options().stream()
                                .map(o -> new PluginClusterChoice(o.value(), o.label()))
                                .toList(),
                        f.defaultValue(),
                        f.help(),
                        f.showWhen() == null
                                ? null
                                : new PluginClusterShownWhen(
                                        f.showWhen().field(), f.showWhen().equals())))
                .toList();
    }

    static List<PluginClusterFactView> facts(List<ClusterStatus.Fact> facts) {
        return facts.stream()
                .map(f -> new PluginClusterFactView(f.label(), f.value()))
                .toList();
    }
}
