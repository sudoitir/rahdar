package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.EqualsAndHashCode;

/** What an operator entered for a cluster, by field name. It does not change: {@link #with} gives another one. */
@PluginApi
@EqualsAndHashCode
public final class ClusterConfig {

    private final Map<String, Object> values;
    private final Map<String, String> secrets;

    private ClusterConfig(Map<String, Object> values, Map<String, String> secrets) {
        this.values = Map.copyOf(values);
        this.secrets = Map.copyOf(secrets);
    }

    public static ClusterConfig of(Map<String, Object> values, Map<String, String> secrets) {
        return new ClusterConfig(values, secrets);
    }

    /** The fields that are not secret: strings, numbers and booleans. */
    public Map<String, Object> values() {
        return values;
    }

    /** The secret fields. No {@code toString} shows one. */
    public Map<String, String> secrets() {
        return secrets;
    }

    /** With another value for a field that is not secret, or without it when {@code value} is null. */
    public ClusterConfig with(String field, Object value) {
        Map<String, Object> changed = new HashMap<>(values);
        if (value == null) {
            changed.remove(field);
        } else {
            changed.put(field, value);
        }
        return new ClusterConfig(changed, secrets);
    }

    /** With another value for a secret field, or without it when {@code value} is null. */
    public ClusterConfig withSecret(String field, String value) {
        Map<String, String> changed = new HashMap<>(secrets);
        if (value == null) {
            changed.remove(field);
        } else {
            changed.put(field, value);
        }
        return new ClusterConfig(values, changed);
    }

    /** The value as text, or null when it was left empty. */
    public String text(String field) {
        Object value = values.get(field);
        return value == null ? null : value.toString();
    }

    /** Null when it was left empty. */
    public Number number(String field) {
        return (Number) values.get(field);
    }

    public boolean flag(String field) {
        return Boolean.TRUE.equals(values.get(field));
    }

    /** A {@code duration} field, or null when it was left empty. */
    public Duration duration(String field) {
        String value = text(field);
        return value == null ? null : Duration.parse(value);
    }

    /** Null when it was left empty. */
    public String secret(String field) {
        return secrets.get(field);
    }

    @Override
    public String toString() {
        return "ClusterConfig[values=" + values + ", secrets="
                + secrets.keySet().stream()
                        .sorted()
                        .map(name -> name + "=" + SecretRedactor.MASK)
                        .collect(Collectors.joining(", ", "{", "}"))
                + "]";
    }
}
