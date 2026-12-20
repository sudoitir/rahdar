package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.QueryResult.NodeOutcome;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.security.Actor;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import io.github.sudoitir.rahdar.platform.governance.MessageContent;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What the editor offers to complete: the names of headers, properties and JSON paths that messages carry, and the
 * values a field takes. They come from a small sample read once and reused for a short time.
 *
 * <p>The cache holds raw values, so what it keeps is bounded (at most {@value #MAX_VALUES} values of at most
 * {@value #MAX_VALUE_CHARS} characters for a cluster and a field, and {@code sample-cache-entries} entries) and its
 * key never names the caller. Nothing about the caller is cached either: every request asks again which clusters the
 * caller may read and governs each value with that caller's own clear access before it is shown or matched against
 * what they typed, so a prefix cannot be used to probe a value the caller sees masked. Each read of the brokers or
 * the index, never a hit, is one {@code sql.sample} audit event.
 */
@Component
@Slf4j
public class FieldSampler {

    static final int MAX_VALUES = 50;
    static final int MAX_VALUE_CHARS = 256;
    static final int MAX_ITEMS = 50;
    private static final int MAX_CLUSTERS = 8;
    private static final int SAMPLE_MESSAGES = 50;
    private static final int MAX_JSON_DEPTH = 4;
    private static final List<String> HEADERS = List.of("correlationId", "groupId", "userId", "replyTo", "jmsType");

    /** What to complete. */
    public enum Kind {
        HEADER,
        PROPERTY,
        JSON_PATH,
        VALUE
    }

    /**
     * @param from the FROM pattern the search names
     * @param clusterIds the clusters to sample, or null for every one the caller may read
     * @param field for {@link Kind#VALUE}, the field whose values are wanted: a header, {@code props.name} or
     *     {@code body->>'path'}
     * @param prefix what the caller has typed of the word
     */
    public record Request(String from, List<UUID> clusterIds, Kind kind, String field, String prefix) {}

    /** One offer: the text, where it was seen, and whether the caller sees it masked. */
    public record Item(String label, String detail, boolean masked) {}

    public record Answer(List<Item> items, int sampled, int clusters) {}

    /** A value, or a name when {@code value} is null, with the destination it was read from. */
    record Sample(String destination, String name, String value) {}

    private record Key(UUID cluster, String from, Kind kind, String field) {}

    private record Cached(Instant at, List<Sample> samples, int messages) {}

    private final QueryScopeResolver scopes;
    private final SqlQueryParser parser;
    private final QueryPlanner planner;
    private final BrokerQueryExecutor brokerExecutor;
    private final IndexQueryExecutor indexExecutor;
    private final SqlGovernance governance;
    private final AuditService audit;
    private final ActorResolver actors;
    private final SqlProperties properties;
    private final Clock clock;
    private final JsonMapper json = JsonMapper.builder().build();
    private final Map<Key, Cached> cache;

    public FieldSampler(
            QueryScopeResolver scopes,
            SqlQueryParser parser,
            QueryPlanner planner,
            BrokerQueryExecutor brokerExecutor,
            IndexQueryExecutor indexExecutor,
            SqlGovernance governance,
            AuditService audit,
            ActorResolver actors,
            SqlProperties properties,
            Clock clock) {
        this.scopes = scopes;
        this.parser = parser;
        this.planner = planner;
        this.brokerExecutor = brokerExecutor;
        this.indexExecutor = indexExecutor;
        this.governance = governance;
        this.audit = audit;
        this.actors = actors;
        this.properties = properties;
        this.clock = clock;
        int bound = Math.max(1, properties.sampleCacheEntries());
        this.cache = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Key, Cached> eldest) {
                return size() > bound;
            }
        };
    }

    /** How many entries the cache holds now; for tests and the diagnostics of the bound. */
    synchronized int cached() {
        return cache.size();
    }

    /** Offers for what the caller is typing, from the clusters the caller may read now. */
    public Answer complete(Request request) {
        QueryAst ast = parser.parse("SELECT * FROM " + from(request.from()));
        List<ScopedCluster> readable = scopes.resolve(ast).searched().stream()
                .filter(c ->
                        request.clusterIds() == null || request.clusterIds().contains(c.id()))
                .limit(MAX_CLUSTERS)
                .toList();
        String prefix = request.prefix() == null ? "" : request.prefix().toLowerCase(Locale.ROOT);
        Map<String, Item> items = new LinkedHashMap<>();
        Map<String, Set<String>> where = new HashMap<>();
        int messages = 0;
        for (ScopedCluster cluster : readable) {
            Cached held = sample(cluster, request);
            if (held == null) {
                continue;
            }
            messages += held.messages();
            boolean clear = governance.clearAccess(cluster.id(), ast.subscriptionPattern());
            for (Sample sample : held.samples()) {
                Shown shown = shown(cluster.id(), request, sample, clear);
                if (shown != null
                        && shown.label().toLowerCase(Locale.ROOT).startsWith(prefix)
                        && items.size() < MAX_ITEMS) {
                    items.putIfAbsent(shown.label(), new Item(shown.label(), null, shown.masked()));
                    where.computeIfAbsent(shown.label(), k -> new LinkedHashSet<>())
                            .add(cluster.name());
                }
            }
        }
        List<Item> out = items.values().stream()
                .map(i -> new Item(i.label(), "in " + String.join(", ", first(where.get(i.label()), 3)), i.masked()))
                .toList();
        return new Answer(out, messages, readable.size());
    }

    private static Collection<String> first(Set<String> names, int n) {
        return names.stream().limit(n).toList();
    }

    private static String from(String pattern) {
        if (pattern != null && pattern.startsWith("regex(")) {
            return pattern;
        }
        return "\"" + (pattern == null ? "*" : pattern.replace("\"", "\"\"")) + "\"";
    }

    // ---- the sample -----------------------------------------------------------

    private Cached sample(ScopedCluster cluster, Request request) {
        Key key = new Key(cluster.id(), request.from(), request.kind(), request.field());
        synchronized (this) {
            Cached held = cache.get(key);
            if (held != null && held.at().plus(properties.sampleTtl()).isAfter(clock.instant())) {
                return held;
            }
        }
        Cached read = read(cluster, request);
        if (read != null) {
            synchronized (this) {
                cache.put(key, read);
            }
        }
        return read;
    }

    private Cached read(ScopedCluster cluster, Request request) {
        Actor actor = actors.resolve();
        AuditEvent event = audit.begin(
                actor,
                "sql.sample",
                "CLUSTER",
                request.from(),
                cluster.id(),
                null,
                Map.of("kind", request.kind().name()),
                false);
        List<Row> rows = new ArrayList<>();
        try {
            QueryAst ast = parser.parse("SELECT * FROM " + from(request.from()) + " LIMIT " + SAMPLE_MESSAGES);
            QueryPlan plan = planner.plan(cluster.id(), ast);
            BrokerQueryExecutor.Sink sink = new BrokerQueryExecutor.Sink() {
                @Override
                public void row(Row row) {
                    rows.add(row);
                }

                @Override
                public void nodeFinished(NodeOutcome outcome) {
                    // The rows are what a sample keeps.
                }

                @Override
                public boolean isCancelled() {
                    return rows.size() >= SAMPLE_MESSAGES;
                }
            };
            if (plan.resolvedSource() == QueryAst.Source.INDEX) {
                indexExecutor.execute(cluster.id(), plan, sink);
            } else {
                brokerExecutor.execute(cluster.id(), plan, sink);
            }
            audit.succeed(event, rows.size());
        } catch (RuntimeException e) {
            log.debug("A field sample of {} failed", cluster.name(), e);
            audit.fail(event, e.getMessage());
            return null;
        }
        return new Cached(clock.instant(), extract(rows, request), rows.size());
    }

    private List<Sample> extract(List<Row> rows, Request request) {
        Set<Sample> found = new LinkedHashSet<>();
        for (Row row : rows) {
            switch (request.kind()) {
                case HEADER ->
                    HEADERS.forEach(h -> {
                        if (header(row, h) != null) {
                            found.add(new Sample(row.destination(), h, null));
                        }
                    });
                case PROPERTY ->
                    row.properties().keySet().forEach(p -> found.add(new Sample(row.destination(), p, null)));
                case JSON_PATH -> paths(row).forEach(p -> found.add(new Sample(row.destination(), p, null)));
                case VALUE -> {
                    String value = valueOf(row, request.field());
                    if (value != null) {
                        found.add(new Sample(row.destination(), request.field(), cut(value)));
                    }
                }
            }
            if (found.size() >= MAX_VALUES) {
                break;
            }
        }
        return found.stream().limit(MAX_VALUES).toList();
    }

    private static String cut(String value) {
        return value.length() <= MAX_VALUE_CHARS ? value : value.substring(0, MAX_VALUE_CHARS);
    }

    private static String header(Row row, String name) {
        return switch (name) {
            case "correlationId" -> row.correlationId();
            case "groupId" -> row.groupId();
            case "userId" -> row.userId();
            case "replyTo" -> row.replyTo();
            case "jmsType" -> row.jmsType();
            default -> null;
        };
    }

    /** The value of a header, a property ({@code props.name}) or a JSON path ({@code body->>'a.b'}) of a row. */
    private String valueOf(Row row, String field) {
        if (field == null) {
            return null;
        }
        if (field.startsWith("props.")) {
            Object value = row.properties().get(field.substring("props.".length()));
            return value == null ? null : String.valueOf(value);
        }
        if (field.startsWith("body->>'") && field.endsWith("'")) {
            return at(row, field.substring("body->>'".length(), field.length() - 1));
        }
        return header(row, field);
    }

    private String at(Row row, String path) {
        JsonNode node = parse(row);
        for (String step : path.split("\\.")) {
            if (node == null) {
                return null;
            }
            node = node.isArray() && step.chars().allMatch(Character::isDigit)
                    ? node.get(Integer.parseInt(step))
                    : node.get(step);
        }
        return node == null || node.isNull() || node.isContainer() ? null : node.asString();
    }

    private JsonNode parse(Row row) {
        if (row.body() == null || row.bodyBase64() || row.body().isBlank()) {
            return null;
        }
        try {
            return json.readTree(row.body());
        } catch (RuntimeException _) {
            return null;
        }
    }

    private List<String> paths(Row row) {
        JsonNode root = parse(row);
        List<String> out = new ArrayList<>();
        if (root != null) {
            walk(root, "", 0, out);
        }
        return out;
    }

    private void walk(JsonNode node, String prefix, int depth, List<String> out) {
        if (depth >= MAX_JSON_DEPTH) {
            return;
        }
        if (node.isObject()) {
            node.properties().forEach(e -> {
                String path = prefix.isEmpty() ? e.getKey() : prefix + "." + e.getKey();
                if (e.getValue().isContainer()) {
                    walk(e.getValue(), path, depth + 1, out);
                } else {
                    out.add(path);
                }
            });
        } else if (node.isArray()) {
            for (int i = 0; i < node.size() && i < 3; i++) {
                String path = prefix.isEmpty() ? String.valueOf(i) : prefix + "." + i;
                if (node.get(i).isContainer()) {
                    walk(node.get(i), path, depth + 1, out);
                } else {
                    out.add(path);
                }
            }
        }
    }

    // ---- governance, per request ---------------------------------------------

    private record Shown(String label, boolean masked) {}

    /**
     * The sample as this caller sees it: names are shown as they are, a value only as governance returns it. Null when
     * governance returned nothing for a caller without clear access: the raw value is never shown then.
     */
    private Shown shown(UUID cluster, Request request, Sample sample, boolean clear) {
        if (sample.value() == null) {
            return new Shown(sample.name(), false);
        }
        MessageContent content = content(request.field(), sample.value());
        GovernedMessage governed = governance.governContent(cluster, sample.destination(), clear, content);
        String served = served(governed, request.field());
        if (served == null && !clear) {
            return null;
        }
        boolean masked = served != null && !served.equals(sample.value());
        return new Shown(served == null ? sample.value() : served, masked);
    }

    private MessageContent content(String field, String value) {
        if (field.startsWith("props.")) {
            return new MessageContent(Map.of(), Map.of(field.substring("props.".length()), value), null, false, null);
        }
        if (field.startsWith("body->>'")) {
            String path = field.substring("body->>'".length(), field.length() - 1);
            return new MessageContent(Map.of(), Map.of(), nested(path, value), false, null);
        }
        return new MessageContent(Map.of(field, value), Map.of(), null, false, null);
    }

    /** {@code a.b} and {@code x} as {@code {"a":{"b":"x"}}}: the value at the place the policy looks for it. */
    private String nested(String path, String value) {
        Object tree = value;
        String[] steps = path.split("\\.");
        for (int i = steps.length - 1; i >= 0; i--) {
            tree = Map.of(steps[i], tree);
        }
        try {
            return json.writeValueAsString(tree);
        } catch (RuntimeException _) {
            return null;
        }
    }

    private String served(GovernedMessage governed, String field) {
        if (field.startsWith("props.")) {
            Object value = governed.properties().get(field.substring("props.".length()));
            return value == null ? null : String.valueOf(value);
        }
        if (field.startsWith("body->>'")) {
            if (governed.body() == null) {
                return null;
            }
            String path = field.substring("body->>'".length(), field.length() - 1);
            try {
                JsonNode node = json.readTree(governed.body());
                for (String step : path.split("\\.")) {
                    node = node == null ? null : node.get(step);
                }
                return node == null || node.isContainer() ? null : node.asString();
            } catch (RuntimeException _) {
                return null;
            }
        }
        return governed.headers().get(field);
    }
}
