package io.github.sudoitir.rahdar.feature.sets;

import io.github.sudoitir.rahdar.feature.sets.SetYaml.Field;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Fields;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Items;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Text;
import io.github.sudoitir.rahdar.feature.sets.SetYaml.Value;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Reads a set and its values into the entries of each kind, or says everything that is wrong with them. */
@Component
class SetReader {

    static final int MAX_ENTRIES = 5_000;
    static final int MAX_CLUSTERS = 20;

    private static final String FORMAT = "1";
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9.-]{0,99}");
    private static final Set<String> VALUES_FIELDS = Set.of("format", "clusters", "values");
    private static final Set<String> CLUSTER_FIELDS = Set.of("environment", "name");

    private final List<SetKind<?>> kinds;
    private final SetBinder binder;
    private final ClusterDirectory clusters;
    private final ClusterEnvironmentIndex environments;
    private final ClusterAccessGuard access;
    private final BrokerSystems systems;

    SetReader(
            List<SetKind<?>> kinds,
            SetBinder binder,
            ClusterDirectory clusters,
            ClusterEnvironmentIndex environments,
            ClusterAccessGuard access,
            BrokerSystems systems) {
        this.kinds =
                kinds.stream().sorted(Comparator.comparingInt(SetKind::order)).toList();
        this.binder = binder;
        this.clusters = clusters;
        this.environments = environments;
        this.access = access;
        this.systems = systems;
    }

    /** The set as it was read: its clusters, and its entries by kind in the order they are planned. */
    record Read(String name, List<SetPlan.Cluster> clusters, List<Section<?>> sections) {}

    record Section<E extends Record>(SetKind<E> kind, List<Entry<E>> entries) {}

    /** @param cluster the alias of its cluster, or null */
    record Entry<E extends Record>(String cluster, String name, int line, Declared<E> declared) {}

    Read read(String document, String valuesDocument) {
        SetMistakes mistakes = new SetMistakes();
        Fields set = SetYaml.read(SetProblem.SET, document, mistakes);
        boolean valued = valuesDocument != null && !valuesDocument.isBlank();
        Fields values = valued ? SetYaml.read(SetProblem.VALUES, valuesDocument, mistakes) : null;
        if (set == null || valued && values == null) {
            // What is said about one document depends on the other.
            mistakes.throwIfAny();
        }
        Set<String> known = kinds.stream().map(SetKind::section).collect(Collectors.toCollection(TreeSet::new));
        known.addAll(Set.of("format", "set", "clusters"));
        refuseOthers(SetProblem.SET, set, known, "", mistakes);
        requireFormat(SetProblem.SET, set, mistakes);
        if (values != null) {
            refuseOthers(SetProblem.VALUES, values, VALUES_FIELDS, "", mistakes);
            requireFormat(SetProblem.VALUES, values, mistakes);
        }
        String name = name(set, mistakes);
        Map<String, SetPlan.Cluster> aliases = aliases(set, values, mistakes);
        SetValues replacing = new SetValues(nested(SetProblem.VALUES, values, "values", mistakes), mistakes);
        List<Section<?>> sections = new ArrayList<>();
        int entries = 0;
        for (SetKind<?> kind : kinds) {
            Field field = set.fields().get(kind.section());
            if (field == null) {
                continue;
            }
            if (!(field.value() instanceof Items items)) {
                mistakes.add(SetProblem.SET, field.line(), null, kind.section(), "It must be a list.");
                continue;
            }
            entries += items.items().size();
            if (items.items().size() > kind.most()) {
                mistakes.add(
                        SetProblem.SET,
                        field.line(),
                        null,
                        kind.section(),
                        "A set has at most " + kind.most() + " of these. Split it into several sets.");
                continue;
            }
            if (entries > MAX_ENTRIES) {
                mistakes.add(
                        SetProblem.SET,
                        field.line(),
                        null,
                        kind.section(),
                        "The set has more than " + MAX_ENTRIES + " entries. Split it into several sets.");
                break;
            }
            sections.add(section(kind, (Items) replacing.resolve(items), aliases, mistakes));
        }
        replacing.refuseUnused();
        mistakes.throwIfAny();
        return new Read(name, List.copyOf(aliases.values()), sections);
    }

    private static void refuseOthers(
            String document, Fields fields, Set<String> known, String prefix, SetMistakes mistakes) {
        fields.fields().forEach((name, field) -> {
            if (!known.contains(name)) {
                mistakes.add(
                        document,
                        field.line(),
                        null,
                        prefix + SetYaml.shown(name),
                        "There is no such field. Use " + String.join(", ", new TreeSet<>(known)) + ".");
            }
        });
    }

    private static void requireFormat(String document, Fields fields, SetMistakes mistakes) {
        Field format = fields.fields().get("format");
        if (format == null || !(format.value() instanceof Text text) || !FORMAT.equals(text.text())) {
            mistakes.add(
                    document,
                    format == null ? fields.line() : format.line(),
                    null,
                    "format",
                    "Write format: 1. No other format is read.");
        }
    }

    private static String name(Fields set, SetMistakes mistakes) {
        Field field = set.fields().get("set");
        if (field != null
                && field.value() instanceof Text text
                && text.text() != null
                && NAME.matcher(text.text()).matches()) {
            return text.text();
        }
        mistakes.add(
                SetProblem.SET,
                field == null ? set.line() : field.line(),
                null,
                "set",
                "Name the set with up to 100 lowercase letters, digits, dots and hyphens.");
        return null;
    }

    /** The fields under a name; null when there is none, or when it is not that. */
    private static Fields nested(String document, Fields in, String name, SetMistakes mistakes) {
        Field field = in == null ? null : in.fields().get(name);
        if (field == null || field.value() instanceof Text text && text.text() == null) {
            return null;
        }
        if (field.value() instanceof Fields fields) {
            return fields;
        }
        mistakes.add(document, field.line(), null, name, "It must hold fields of its own.");
        return null;
    }

    // ---- clusters ----------------------------------------------------------------------------------------

    /** The clusters by alias. One that could not be found has a null id, so that its entries are still checked. */
    private Map<String, SetPlan.Cluster> aliases(Fields set, Fields values, SetMistakes mistakes) {
        Map<String, SetPlan.Cluster> found = new LinkedHashMap<>();
        Fields places = nested(SetProblem.VALUES, values, "clusters", mistakes);
        Field declared = set.fields().get("clusters");
        if (declared != null && !(declared.value() instanceof Items)) {
            mistakes.add(
                    SetProblem.SET, declared.line(), null, "clusters", "It must be a list of names, as in [main].");
            declared = null;
        }
        if (declared != null) {
            List<Value> aliases = ((Items) declared.value()).items();
            if (aliases.size() > MAX_CLUSTERS) {
                mistakes.add(
                        SetProblem.SET,
                        declared.line(),
                        null,
                        "clusters",
                        "A set has at most " + MAX_CLUSTERS + " clusters. Split it into several sets.");
                return found;
            }
            Clusters visible = new Clusters();
            for (Value value : aliases) {
                if (!(value instanceof Text(String alias, int line))
                        || alias == null
                        || !NAME.matcher(alias).matches()) {
                    mistakes.add(
                            SetProblem.SET,
                            value.line(),
                            null,
                            "clusters",
                            "Name it with lowercase letters, digits, dots and hyphens. The values say which cluster it is.");
                } else if (found.containsKey(alias)) {
                    mistakes.add(SetProblem.SET, line, null, "clusters", alias + " is here twice. Remove one.");
                } else {
                    SetPlan.Cluster cluster = place(alias, line, places, visible, mistakes);
                    found.values().stream()
                            .filter(other -> other.id() != null && other.id().equals(cluster.id()))
                            .findFirst()
                            .ifPresent(other -> mistakes.add(
                                    SetProblem.SET,
                                    line,
                                    null,
                                    "clusters",
                                    alias + " and " + other.alias() + " are the same cluster. Use one name for it."));
                    found.put(alias, cluster);
                }
            }
        }
        if (places != null) {
            places.fields().forEach((alias, field) -> {
                if (!found.containsKey(alias)) {
                    mistakes.add(
                            SetProblem.VALUES,
                            field.line(),
                            null,
                            "clusters." + SetYaml.shown(alias),
                            "The set has no such cluster. Add it to the set's clusters, or remove it here.");
                }
            });
        }
        return found;
    }

    private SetPlan.Cluster place(String alias, int line, Fields places, Clusters visible, SetMistakes mistakes) {
        SetPlan.Cluster unknown = new SetPlan.Cluster(alias, null, null, null, null);
        Field field = places == null ? null : places.fields().get(alias);
        if (field == null) {
            mistakes.add(
                    SetProblem.SET,
                    line,
                    null,
                    "clusters",
                    "The values do not say which cluster " + alias + " is. Add clusters: { " + alias
                            + ": { name: … } } to them.");
            return unknown;
        }
        String at = "clusters." + alias;
        if (!(field.value() instanceof Fields place)) {
            mistakes.add(
                    SetProblem.VALUES,
                    field.line(),
                    null,
                    at,
                    "Give its name, and its environment when several clusters have that name, or environment: null for"
                            + " the one without.");
            return unknown;
        }
        refuseOthers(SetProblem.VALUES, place, CLUSTER_FIELDS, at + ".", mistakes);
        String environment = text(place, "environment");
        String name = text(place, "name");
        boolean without = place.get("environment") instanceof Text written && written.text() == null;
        if (name == null || environment == null && !without && place.fields().containsKey("environment")) {
            String missing = name == null ? "name" : "environment";
            mistakes.add(SetProblem.VALUES, field.line(), null, at + "." + missing, "Give it one name.");
            return unknown;
        }
        List<SetPlan.Cluster> matches = visible.named(name, environment, without);
        if (matches.size() == 1) {
            SetPlan.Cluster found = matches.getFirst();
            return new SetPlan.Cluster(alias, found.id(), found.name(), found.environment(), systems.idOf(found.id()));
        }
        // One they may not see gets the words of one that does not exist.
        mistakes.add(
                SetProblem.VALUES, field.line(), null, at, notOne(matches, SetYaml.shown(name), environment, without));
        return unknown;
    }

    private static String notOne(List<SetPlan.Cluster> matches, String name, String environment, boolean without) {
        if (matches.isEmpty()) {
            String where = environment == null ? "" : " in " + SetYaml.shown(environment);
            return "There is no cluster named " + name + (without ? " without an environment" : where)
                    + ", or you may not see it. Correct the name, or ask for access.";
        }
        if (matches.stream().allMatch(cluster -> cluster.environment() == null)) {
            return "Several clusters without an environment are named " + name
                    + ", so a set cannot tell them apart. Rename one of them, or put it in an environment.";
        }
        return "Several clusters are named " + name
                + ". Add its environment, or environment: null for the one without.";
    }

    private static String text(Fields fields, String name) {
        return fields.get(name) instanceof Text text
                        && text.text() != null
                        && !text.text().isBlank()
                ? text.text()
                : null;
    }

    /** The clusters the caller may see, read when the first one is looked for. */
    private final class Clusters {
        private List<SetPlan.Cluster> all;

        List<SetPlan.Cluster> named(String name, String environment, boolean without) {
            if (all == null) {
                List<RegisteredCluster> visible = clusters.clusters().stream()
                        .filter(cluster -> access.mayVisible(cluster.getId()))
                        .toList();
                Map<UUID, String> names = environments.environmentNames(visible.stream()
                        .map(cluster -> environments.environmentOf(cluster.getId()))
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
                all = visible.stream().map(cluster -> of(cluster, names)).toList();
            }
            return all.stream()
                    .filter(c -> c.name().equals(name))
                    .filter(c -> without
                            ? c.environment() == null
                            : environment == null || environment.equals(c.environment()))
                    .toList();
        }

        private SetPlan.Cluster of(RegisteredCluster cluster, Map<UUID, String> names) {
            UUID environment = environments.environmentOf(cluster.getId());
            return new SetPlan.Cluster(
                    null,
                    cluster.getId(),
                    cluster.getName(),
                    environment == null ? null : names.get(environment),
                    null);
        }
    }

    // ---- entries -----------------------------------------------------------------------------------------

    private <E extends Record> Section<E> section(
            SetKind<E> kind, Items items, Map<String, SetPlan.Cluster> aliases, SetMistakes mistakes) {
        List<Entry<E>> entries = new ArrayList<>();
        Map<List<String>, Integer> seen = new HashMap<>();
        for (int i = 0; i < items.items().size(); i++) {
            Value value = items.items().get(i);
            if (!(value instanceof Fields fields)) {
                mistakes.add(SetProblem.SET, value.line(), kind.noun() + " " + (i + 1), null, "It must hold fields.");
                continue;
            }
            Entry<E> entry = entry(kind, i, fields, aliases, mistakes);
            if (entry == null) {
                continue;
            }
            Integer first = seen.putIfAbsent(
                    List.of(entry.cluster() == null ? "" : entry.cluster(), entry.name()), entry.line());
            if (first != null) {
                mistakes.add(
                        SetProblem.SET,
                        entry.line(),
                        kind.noun() + " " + entry.name(),
                        null,
                        "It is declared twice: line " + first + " has it too. Remove one.");
            }
            entries.add(entry);
        }
        return new Section<>(kind, entries);
    }

    private <E extends Record> Entry<E> entry(
            SetKind<E> kind, int index, Fields fields, Map<String, SetPlan.Cluster> aliases, SetMistakes mistakes) {
        String named = text(fields, "name");
        String label = kind.noun() + " " + (named == null ? String.valueOf(index + 1) : SetYaml.shown(named));
        SetBinder.Report report = (line, field, message) -> mistakes.add(SetProblem.SET, line, label, field, message);
        Fields own = fields;
        String alias = null;
        boolean placed = true;
        if (kind.onCluster()) {
            Map<String, Field> rest = new LinkedHashMap<>(fields.fields());
            Field cluster = rest.remove("cluster");
            own = new Fields(rest, fields.line());
            alias = text(fields, "cluster");
            placed = placed(kind, fields, cluster, alias, aliases, report);
        }
        Declared<E> declared = binder.bind(kind, own, report);
        if (declared == null) {
            return null;
        }
        int before = mistakes.total();
        Fields written = own;
        kind.check(declared.entry(), (field, message) -> {
            Field at = field == null ? null : SetBinder.find(written, field);
            report.add(at == null ? fields.line() : at.line(), field, message);
        });
        return placed && mistakes.total() == before
                ? new Entry<>(alias, kind.name(declared.entry()), fields.line(), declared)
                : null;
    }

    private boolean placed(
            SetKind<?> kind,
            Fields fields,
            Field written,
            String alias,
            Map<String, SetPlan.Cluster> aliases,
            SetBinder.Report report) {
        if (written == null) {
            report.add(fields.line(), "cluster", "It is missing. Name one of the set's clusters.");
            return false;
        }
        if (alias == null || !aliases.containsKey(alias)) {
            report.add(
                    written.line(), "cluster", "The set has no such cluster. Add it to clusters, or correct the name.");
            return false;
        }
        SetPlan.Cluster cluster = aliases.get(alias);
        if (cluster.id() == null) {
            return false;
        }
        String needed = kind.system().orElse(null);
        String system = cluster.system();
        if (needed != null && !needed.equals(system)) {
            report.add(
                    written.line(),
                    "cluster",
                    alias + " is " + systems.nameOf(system) + ". A " + kind.noun() + " here needs "
                            + systems.nameOf(needed) + ".");
            return false;
        }
        return true;
    }
}
