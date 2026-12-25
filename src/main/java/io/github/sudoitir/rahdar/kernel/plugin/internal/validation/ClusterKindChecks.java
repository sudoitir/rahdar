package io.github.sudoitir.rahdar.kernel.plugin.internal.validation;

import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.ClusterKind;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.Field;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.Metric;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The kinds of cluster a plugin declares, and the metrics that measure them. */
final class ClusterKindChecks {

    private static final int MAX_KINDS = 8;
    private static final int MAX_FIELDS = 40;
    private static final int MIN_POLL_SECONDS = 10;
    private static final int MAX_POLL_SECONDS = 3600;

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,40}");
    private static final Pattern FIELD_NAME = Pattern.compile("[a-z][A-Za-z0-9]{0,40}");
    private static final Set<String> REGISTRATIONS = Set.of("fields", "form", "plugin");
    private static final Set<String> AUTH =
            Set.of("none", "basic", "bearer", "api-key", "oauth2-client-credentials", "client-certificate");
    private static final Set<String> TYPES =
            Set.of("text", "textarea", "url", "hosts", "number", "boolean", "select", "duration", "json");
    private static final Set<String> NOT_SECRET = Set.of("boolean", "select", "url", "hosts");

    private final PluginDescriptor descriptor;
    private final List<Violation> violations;

    ClusterKindChecks(PluginDescriptor descriptor, List<Violation> violations) {
        this.descriptor = descriptor;
        this.violations = violations;
    }

    void check() {
        List<ClusterKind> kinds = descriptor.clusterKinds();
        boolean measuresOthers = descriptor.metrics().stream().anyMatch(m -> m.of() != null);
        if (descriptor.schemaVersion() < 2 && (!kinds.isEmpty() || measuresOthers)) {
            refuse(
                    "schema-version",
                    "plugin.json declares clusterKinds or a metric's of, which schemaVersion 1 does not have.",
                    "Set schemaVersion to 2 and name an api instead of a contract.");
        }
        if (kinds.size() > MAX_KINDS) {
            refuse(
                    "cluster-kinds",
                    "The plugin declares %d kinds of cluster; at most %d are allowed."
                            .formatted(kinds.size(), MAX_KINDS),
                    "Declare fewer kinds, and tell variants apart with a field.");
        }
        Set<String> ids = new HashSet<>();
        for (ClusterKind kind : kinds) {
            checkKind(kind, ids);
        }
        checkMetrics(ids);
    }

    private void checkKind(ClusterKind kind, Set<String> ids) {
        String prefix = descriptor.id() + ":";
        String id = kind.id();
        if (id == null
                || !id.startsWith(prefix)
                || !NAME.matcher(id.substring(prefix.length())).matches()) {
            refuse(
                    "cluster-kind-id",
                    "Cluster kind \"%s\" is not a valid id under \"%s\".".formatted(id, prefix),
                    "Name every kind \"%s<name>\", with lowercase letters, digits and '-' after the colon."
                            .formatted(prefix));
        } else if (!ids.add(id)) {
            refuse(
                    "cluster-kind-id",
                    "Cluster kind \"%s\" is declared twice.".formatted(id),
                    "Declare each kind once.");
        }
        if (blank(kind.label()) || blank(kind.labelPlural())) {
            refuse(
                    "cluster-kind-label",
                    "Cluster kind \"%s\" needs a label and a labelPlural.".formatted(id),
                    "Say what one is called and what several are called.");
        }
        if (!REGISTRATIONS.contains(kind.registration())) {
            refuse(
                    "cluster-kind-registration",
                    "Cluster kind \"%s\" has the registration \"%s\".".formatted(id, kind.registration()),
                    "Use fields, form or plugin.");
        } else if (!drawnByRahdar(kind) && !descriptor.ui()) {
            refuse(
                    "cluster-kind-registration",
                    "Cluster kind \"%s\" is registered in the plugin's own screen, but the plugin has none."
                            .formatted(id),
                    "Set ui to true, or use the registration \"fields\".");
        }
        if (kind.configVersion() < 1) {
            refuse(
                    "cluster-kind-config-version",
                    "Cluster kind \"%s\" has the configVersion %d.".formatted(id, kind.configVersion()),
                    "Start at 1.");
        }
        if (kind.pollSeconds() < MIN_POLL_SECONDS || kind.pollSeconds() > MAX_POLL_SECONDS) {
            refuse(
                    "cluster-kind-poll",
                    "Cluster kind \"%s\" is polled every %d s.".formatted(id, kind.pollSeconds()),
                    "Set pollSeconds from %d to %d.".formatted(MIN_POLL_SECONDS, MAX_POLL_SECONDS));
        }
        checkAuth(kind);
        checkFields(kind);
    }

    private static boolean drawnByRahdar(ClusterKind kind) {
        return "fields".equals(kind.registration());
    }

    private void checkAuth(ClusterKind kind) {
        for (String auth : kind.auth()) {
            if (!AUTH.contains(auth)) {
                refuse(
                        "cluster-kind-auth",
                        "Cluster kind \"%s\" offers the sign-in \"%s\".".formatted(kind.id(), auth),
                        "Use one of " + AUTH.stream().sorted().toList() + ", or a secret field.");
            }
        }
        if (kind.auth().contains("client-certificate") && !kind.tls()) {
            refuse(
                    "cluster-kind-auth",
                    "Cluster kind \"%s\" signs in with a client certificate but takes no certificate."
                            .formatted(kind.id()),
                    "Set tls to true.");
        }
    }

    private void checkFields(ClusterKind kind) {
        if (kind.fields().size() > MAX_FIELDS) {
            refuse(
                    "cluster-kind-fields",
                    "Cluster kind \"%s\" has %d fields; at most %d are allowed."
                            .formatted(kind.id(), kind.fields().size(), MAX_FIELDS),
                    "Ask for less, or keep the rest in the plugin's own pages.");
        }
        Map<String, Field> earlier = new HashMap<>();
        for (Field field : kind.fields()) {
            checkField(kind, field, earlier);
            earlier.putIfAbsent(field.name(), field);
        }
    }

    private void checkField(ClusterKind kind, Field field, Map<String, Field> earlier) {
        String where = "Field \"%s\" of cluster kind \"%s\" ".formatted(field.name(), kind.id());
        if (field.name() == null || !FIELD_NAME.matcher(field.name()).matches() || earlier.containsKey(field.name())) {
            refuse(
                    "cluster-kind-field",
                    where + "has no valid name, or one used twice.",
                    "Use a distinct camelCase name.");
        }
        if (blank(field.label())) {
            refuse("cluster-kind-field", where + "has no label.", "Say what the operator enters.");
        }
        if (field.type() == null || !TYPES.contains(field.type())) {
            refuse(
                    "cluster-kind-field",
                    where + "has the type \"%s\".".formatted(field.type()),
                    "Use one of " + TYPES.stream().sorted().toList() + ".");
            return;
        }
        if ("json".equals(field.type()) && drawnByRahdar(kind)) {
            refuse(
                    "cluster-kind-field",
                    where + "is json, which Rahdar cannot draw.",
                    "Split it into fields, or draw the registration yourself.");
        }
        checkOptions(field, where);
        if (field.secret() && (field.defaultValue() != null || NOT_SECRET.contains(field.type()))) {
            refuse(
                    "cluster-kind-field",
                    where + "is a secret with a default, with a fixed set of values, or an address.",
                    "Remove secret, or remove the default and use a text field. An address has to be seen to be checked.");
        }
        if (field.defaultValue() != null && !fits(field, field.defaultValue())) {
            refuse(
                    "cluster-kind-field",
                    where + "has the default \"%s\", which is not a %s.".formatted(field.defaultValue(), field.type()),
                    "Give a default of the field's own type.");
        }
        if (field.showWhen() != null) {
            Field other = earlier.get(field.showWhen().field());
            Object value = field.showWhen().equals();
            if (other == null || other.secret() || value == null || !fits(other, value)) {
                refuse(
                        "cluster-kind-field",
                        where + "is shown for a value that no earlier field can have.",
                        "Name an earlier field that is not a secret, and one of its values.");
            }
        }
    }

    private void checkOptions(Field field, String where) {
        boolean select = "select".equals(field.type());
        Set<String> values = new HashSet<>();
        boolean distinct =
                field.options().stream().allMatch(o -> !blank(o.value()) && !blank(o.label()) && values.add(o.value()));
        if (select == field.options().isEmpty() || !distinct) {
            refuse(
                    "cluster-kind-field",
                    where + "does not have the options its type asks for.",
                    "Give a select distinct options with a value and a label, and no other field any.");
        }
    }

    private static boolean fits(Field field, Object value) {
        return switch (field.type() == null ? "" : field.type()) {
            case "number" -> value instanceof Number;
            case "boolean" -> value instanceof Boolean;
            case "select" -> field.options().stream().anyMatch(o -> value.equals(o.value()));
            default -> value instanceof String;
        };
    }

    private void checkMetrics(Set<String> kinds) {
        Map<String, String> scopes = new HashMap<>();
        descriptor.permissions().forEach(p -> scopes.put(p.action(), p.scope()));
        for (Metric metric : descriptor.metrics()) {
            String of = metric.target();
            boolean installation = Metric.INSTALLATION.equals(of);
            if (!installation && !Metric.BROKER.equals(of) && !kinds.contains(of)) {
                refuse(
                        "metric-of",
                        "Metric \"%s\" is of \"%s\", which the plugin does not declare.".formatted(metric.name(), of),
                        "Use broker, installation or one of the plugin's clusterKinds.");
            }
            String scope = scopes.get(metric.permission());
            if (installation && scope != null && !"global".equals(scope)) {
                refuse(
                        "metric-of",
                        "Metric \"%s\" is of the installation, but \"%s\" has scope \"%s\"."
                                .formatted(metric.name(), metric.permission(), scope),
                        "Read it with a permission of scope global.");
            }
        }
    }

    private void refuse(String code, String message, String fix) {
        violations.add(new Violation(code, message, fix));
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }
}
