package io.github.sudoitir.rahdar.feature.brokerconfig;

import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument.AddressDecl;
import io.github.sudoitir.rahdar.feature.brokerconfig.BrokerConfigDocument.QueueDecl;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.NodePlan;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Op;
import io.github.sudoitir.rahdar.feature.brokerconfig.Plan.Step;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * One item a configuration change touches, in words an approver reads: the item, and only what differs in it. What a
 * transformer is configured with is never written out, because its properties are the operator's own and may hold a
 * credential.
 *
 * @param kind what sort of item it is, such as "Address setting"
 * @param item what changes, such as "Address setting orders.#"
 * @param from what it holds now, or null when there is nothing
 * @param to what it will hold, or null when it is removed
 */
record ConfigChange(String kind, String item, String from, String to) {

    /** The most changes shown, and kept, of one operation. */
    static final int SHOWN = 20;

    private static final int MAX_TEXT = 400;
    private static final String UNSET = "unset";
    private static final TypeReference<Map<String, Object>> FIELDS = new TypeReference<>() {};

    static final String SECURITY = "Security setting";

    /** A change and how early it is read: who may do what first, then what is removed, then what can lose messages. */
    private record Ranked(int rank, ConfigChange change) {

        static Ranked of(ConfigChange change, boolean loses) {
            if (SECURITY.equals(change.kind())) {
                return new Ranked(0, change);
            }
            if (change.to() == null) {
                return new Ranked(1, change);
            }
            return new Ranked(loses ? 2 : 3, change);
        }
    }

    /** By rank, and within one in the order they came. */
    private static List<ConfigChange> ordered(List<Ranked> changes) {
        return changes.stream()
                .sorted(Comparator.comparingInt(Ranked::rank))
                .map(Ranked::change)
                .toList();
    }

    /** What saving {@code after} over {@code before} changes: security first, then removals, then the rest. */
    static List<ConfigChange> between(BrokerConfigDocument before, BrokerConfigDocument after, ObjectMapper mapper) {
        Map<Item, Map<String, Object>> old = items(before, mapper);
        Map<Item, Map<String, Object>> now = items(after, mapper);
        Set<Item> all = new LinkedHashSet<>(now.keySet());
        all.addAll(old.keySet());
        List<Ranked> out = new ArrayList<>();
        for (Item item : all) {
            Map<String, Object> from = old.get(item);
            Map<String, Object> to = now.get(item);
            if (!Objects.equals(from, to)) {
                out.add(Ranked.of(of(item.kind(), item.kind() + " " + item.name(), from, to), false));
            }
        }
        return ordered(out);
    }

    /** What the plan writes. The same change on several nodes is one, which names them unless it is on every one. */
    static List<ConfigChange> of(Plan plan) {
        List<NodePlan> readable =
                plan.nodes().stream().filter(NodePlan::readable).toList();
        Map<Ranked, List<String>> nodes = new LinkedHashMap<>();
        for (NodePlan node : readable) {
            for (Step step : node.steps()) {
                if (!step.already()) {
                    nodes.computeIfAbsent(
                                    Ranked.of(of(step), !ConfigLoss.of(step).isEmpty()), _ -> new ArrayList<>())
                            .add(node.nodeName());
                }
            }
        }
        return ordered(nodes.entrySet().stream()
                .map(e -> new Ranked(
                        e.getKey().rank(),
                        e.getKey().change().on(e.getValue(), e.getValue().size() == readable.size())))
                .toList());
    }

    private ConfigChange on(List<String> nodes, boolean everyNode) {
        return everyNode ? this : new ConfigChange(kind, item + " on " + String.join(", ", nodes), from, to);
    }

    /** What the step acts on, as an approver reads it, whichever node it is on. */
    static String itemOf(Step step) {
        return kindOf(step) + " " + step.key();
    }

    private static String kindOf(Step step) {
        String section = step.section().name().replace('_', ' ').toLowerCase(Locale.ROOT);
        return section.substring(0, 1).toUpperCase(Locale.ROOT) + section.substring(1);
    }

    private static ConfigChange of(Step step) {
        return of(
                kindOf(step),
                itemOf(step),
                step.before().isEmpty() ? null : step.before(),
                step.op() == Op.REMOVE ? null : step.after());
    }

    private static ConfigChange of(String kind, String item, Map<String, Object> from, Map<String, Object> to) {
        if (to == null) {
            // What is removed may not have been read: it is removed all the same.
            return new ConfigChange(kind, item, from == null ? "present" : text(from, from.keySet(), "present"), null);
        }
        if (from == null) {
            return new ConfigChange(kind, item, null, text(to, to.keySet(), "added"));
        }
        Set<String> differing = new LinkedHashSet<>();
        new TreeMap<>(from)
                .keySet().stream()
                        .filter(key -> !Objects.equals(shown(from.get(key)), shown(to.get(key))))
                        .forEach(differing::add);
        new TreeMap<>(to)
                .keySet().stream().filter(key -> !from.containsKey(key)).forEach(differing::add);
        return new ConfigChange(kind, item, text(from, differing, "as before"), text(to, differing, "changed"));
    }

    /** The first {@value #SHOWN} of them, long values cut, which is what an operation keeps; {@link #key} covers all. */
    static List<ConfigChange> shown(List<ConfigChange> changes) {
        return changes.stream()
                .limit(SHOWN)
                .map(c -> new ConfigChange(c.kind(), c.item(), cut(c.from()), cut(c.to())))
                .toList();
    }

    /** The changes that are not kept, counted by kind, such as "3 address settings, 1 queue"; null when all are. */
    static String rest(List<ConfigChange> changes) {
        if (changes.size() <= SHOWN) {
            return null;
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        changes.stream().skip(SHOWN).forEach(c -> counts.merge(c.kind(), 1, Integer::sum));
        return counts.entrySet().stream()
                .map(e -> e.getValue() + " " + plural(e.getKey().toLowerCase(Locale.ROOT), e.getValue()))
                .collect(Collectors.joining(", "));
    }

    private static String plural(String noun, int count) {
        if (count == 1) {
            return noun;
        }
        return noun + (noun.endsWith("s") ? "es" : "s");
    }

    /** A row for each change kept, also when two long values are cut to the same text, and one that counts the others. */
    static List<DisplayRow> rows(List<ConfigChange> kept, String rest) {
        List<DisplayRow> rows = new ArrayList<>();
        kept.forEach(c -> rows.add(ChangedRows.differing(c.item(), c.from(), c.to())));
        if (rest != null) {
            rows.add(DisplayRow.of("Not listed here", rest + " more"));
        }
        return rows;
    }

    /** A key over every change, those that are not shown too, and over {@code pinned}. */
    static String key(String pinned, List<ConfigChange> changes) {
        String text = pinned + "\n"
                + changes.stream()
                        .map(c -> c.item() + "\t" + c.from() + "\t" + c.to())
                        .collect(Collectors.joining("\n"));
        return HexFormat.of().formatHex(CanonicalJson.hash("config-changes", 1, text), 0, 16);
    }

    // ---- reading ---------------------------------------------------------------

    /** An item of a document: an address may be called what an address setting matches. */
    private record Item(String kind, String name) {}

    /** Every item of the document by what it is called, with its fields. */
    private static Map<Item, Map<String, Object>> items(BrokerConfigDocument doc, ObjectMapper mapper) {
        Map<Item, Map<String, Object>> out = new LinkedHashMap<>();
        for (AddressDecl a : doc.addresses()) {
            out.put(new Item("Address", a.name()), Map.of("routing types", a.routingTypes()));
            for (QueueDecl q : a.queues()) {
                Map<String, Object> fields = fields(q, mapper);
                fields.put("address", a.name());
                out.put(new Item("Queue", q.name()), fields);
            }
        }
        doc.addressSettings().forEach(s -> out.put(new Item("Address setting", s.match()), s.values()));
        doc.securitySettings()
                .forEach(s -> out.put(new Item(SECURITY, s.match()), mapper.convertValue(s.permissions(), FIELDS)));
        doc.diverts().forEach(d -> out.put(new Item("Divert", d.name()), fields(d, mapper)));
        doc.bridges().forEach(b -> out.put(new Item("Bridge", b.name()), fields(b, mapper)));
        return out;
    }

    /** The fields that are declared, without the name, which says which item it is. */
    private static Map<String, Object> fields(Record item, ObjectMapper mapper) {
        Map<String, Object> out = new TreeMap<>(mapper.convertValue(item, FIELDS));
        out.remove("name");
        out.values()
                .removeIf(v -> v == null
                        || (v instanceof Collection<?> c && c.isEmpty())
                        || (v instanceof Map<?, ?> m && m.isEmpty()));
        return out;
    }

    // ---- wording ----------------------------------------------------------------

    private static String text(Map<String, Object> values, Set<String> keys, String hidden) {
        String text = keys.stream()
                .sorted()
                .map(key -> key + " " + (hides(key) && values.containsKey(key) ? hidden : shown(values.get(key))))
                .collect(Collectors.joining(", "));
        return text.isEmpty() ? hidden : text;
    }

    private static String cut(String text) {
        if (text == null || text.length() <= MAX_TEXT) {
            return text;
        }
        // Never between the two halves of one character: such a text cannot be kept at all.
        int end = Character.isHighSurrogate(text.charAt(MAX_TEXT - 1)) ? MAX_TEXT - 1 : MAX_TEXT;
        return text.substring(0, end) + "… (cut here, " + (text.length() - end) + " more characters)";
    }

    /** A credential's reference is a name, and says which one a bridge signs in with. */
    private static boolean hides(String key) {
        return key.toLowerCase(Locale.ROOT).startsWith("transformer")
                || (SecretRedactor.isCredentialKey(key) && !"credentialRef".equals(key));
    }

    private static String shown(Object value) {
        return switch (value) {
            case null -> UNSET;
            case Collection<?> many ->
                many.stream().map(String::valueOf).sorted().collect(Collectors.joining(" + "));
            default -> String.valueOf(value);
        };
    }
}
