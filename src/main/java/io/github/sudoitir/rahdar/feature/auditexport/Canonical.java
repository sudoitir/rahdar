package io.github.sudoitir.rahdar.feature.auditexport;

import io.github.sudoitir.rahdar.kernel.audit.AuditPosition;
import io.github.sudoitir.rahdar.kernel.audit.AuditRecord;
import io.github.sudoitir.rahdar.kernel.auditfeed.HoldEvidence;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The bytes a chain entry hashes: compact JSON with every object's keys sorted and a fixed set of fields, so the same
 * record always gives the same text. {@code params} and {@code outcomeDetail} are embedded as the JSON they hold, written
 * the same way.
 *
 * <p>Chains exist whose hashes were made of exactly this text, so nothing here may change: not a field, its name or how a
 * number is written. {@code CanonicalTest} holds it to entries that were computed once.
 */
final class Canonical {

    private static final String POSITION = "position";
    private static final String OUTCOME = "outcome";
    private static final String ERROR = "error";

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private Canonical() {}

    /** The record with its position in the trail: the body of an EVENT. */
    static String of(AuditRecord r) {
        ObjectNode node = content(r);
        node.set(
                POSITION,
                MAPPER.valueToTree(
                        Map.of("seq", r.position().seq(), "txid", r.position().txid())));
        return sortedText(node);
    }

    /** The record's own content, which stays the same when the record moves to a later position. */
    static String contentOf(AuditRecord r) {
        return sortedText(content(r));
    }

    /**
     * The content of an EVENT's body: the text {@link #contentOf(AuditRecord)} gives for the record it was made from. Hashes
     * that older releases wrote into some parameters are left out. The trail is read without them now ({@code
     * ShownParams}), and a record that was chained before is still the same record.
     */
    static String contentOf(String body) {
        ObjectNode node = (ObjectNode) MAPPER.readTree(body);
        node.remove(POSITION);
        if (node.path("params") instanceof ObjectNode params) {
            if (!"PRODUCE_RECORD".equals(node.path("action").asString(null))) {
                params.remove("paramsHash");
            } else {
                withoutHash(params.path("key"));
                withoutHash(params.path("value"));
                if (params.path("headers").isArray()) {
                    params.path("headers").forEach(Canonical::withoutHash);
                }
            }
        }
        return sortedText(node);
    }

    /**
     * Whether a record with the content {@code before} can have become {@code after}, both from {@code contentOf}. A pending
     * record gets its outcome, once. After that only a refusal still changes, which counts how often it was repeated.
     */
    static boolean canBecome(String before, String after) {
        if (before.equals(after)) {
            return true;
        }
        ObjectNode was = (ObjectNode) MAPPER.readTree(before);
        ObjectNode is = (ObjectNode) MAPPER.readTree(after);
        String outcome = was.path(OUTCOME).asString(null);
        boolean refusedAgain = "REFUSED".equals(outcome)
                && was.path(OUTCOME).equals(is.path(OUTCOME))
                && was.path(ERROR).equals(is.path(ERROR));
        if (!"PENDING".equals(outcome) && !refusedAgain) {
            return false;
        }
        for (ObjectNode node : List.of(was, is)) {
            node.remove(List.of(OUTCOME, ERROR, "affectedCount", "outcomeDetail"));
        }
        return sortedText(was).equals(sortedText(is));
    }

    private static void withoutHash(JsonNode part) {
        if (part instanceof ObjectNode object) {
            object.remove("sha256");
        }
    }

    /** Any object as canonical text: the body of a GAP or an ANCHOR. */
    static String json(Map<String, ?> fields) {
        return sortedText(MAPPER.valueToTree(fields));
    }

    /**
     * Whether an EVENT's body is about this record. What stands beside a body is not hashed, so an entry could otherwise
     * be made to stand for another record.
     */
    static boolean isAbout(String body, Long eventId, AuditPosition position, Instant ts) {
        try {
            JsonNode node = MAPPER.readTree(body);
            return eventId != null
                    && position != null
                    && node.path("id").isIntegralNumber()
                    && node.path("id").asLong() == eventId
                    && node.path(POSITION).path("txid").asLong(-1) == position.txid()
                    && node.path(POSITION).path("seq").asLong(-1) == position.seq()
                    && ts.toString().equals(node.path("ts").asString(null));
        } catch (JacksonException _) {
            return false;
        }
    }

    /**
     * Whether an ANCHOR has the shape of one and names the entry before it. The kind of an entry is not hashed, so a record
     * could otherwise be passed off as something that is compared with nothing.
     */
    static boolean isAnchor(ChainEntry entry) {
        try {
            JsonNode node = MAPPER.readTree(entry.body());
            return isAboutNothing(entry)
                    && has(node, "at", "headHash", "headSeq")
                    && node.path("headSeq").isIntegralNumber()
                    && node.path("headSeq").asLong() == entry.seq() - 1
                    && entry.prevHash().equals(node.path("headHash").asString(null))
                    && isTime(node.path("at"));
        } catch (JacksonException _) {
            return false;
        }
    }

    /** Whether a GAP has the shape of one, for the same reason. */
    static boolean isGap(ChainEntry entry) {
        try {
            JsonNode node = MAPPER.readTree(entry.body());
            JsonNode count = node.path("count");
            return isAboutNothing(entry)
                    && has(node, "count", "from", "to")
                    && (count.isNull() || count.isIntegralNumber() && count.asLong() > 0)
                    && isTime(node.path("from"))
                    && isTime(node.path("to"));
        } catch (JacksonException _) {
            return false;
        }
    }

    private static boolean isAboutNothing(ChainEntry entry) {
        return entry.eventId() == null && entry.position() == null;
    }

    private static boolean has(JsonNode node, String... names) {
        return node.isObject()
                && node.size() == names.length
                && Arrays.stream(names).allMatch(node::has);
    }

    private static boolean isTime(JsonNode node) {
        try {
            return node.isString() && Instant.parse(node.asString()) != null;
        } catch (DateTimeParseException _) {
            return false;
        }
    }

    /** The time that the record of an EVENT names in {@code param}; null when it is not of this action and target. */
    static Instant named(String body, String action, String targetName, String param) {
        // Most bodies need not be parsed for it.
        if (!body.contains(action)) {
            return null;
        }
        JsonNode node = MAPPER.readTree(body);
        JsonNode at = node.path("params").path(param);
        return action.equals(string(node, "action")) && targetName.equals(string(node, "targetName")) && isTime(at)
                ? Instant.parse(at.asString())
                : null;
    }

    /** What a legal hold can name of the record of an EVENT. */
    static HoldEvidence.Gone gone(ChainEntry entry) {
        JsonNode node = MAPPER.readTree(entry.body());
        String cluster = string(node, "clusterId");
        return new HoldEvidence.Gone(
                entry.eventId(),
                entry.ts(),
                cluster == null ? null : UUID.fromString(cluster),
                string(node, "username"),
                string(node, "action"),
                string(node, "targetType"),
                string(node, "targetName"));
    }

    private static String string(JsonNode node, String name) {
        return node.path(name).isString() ? node.path(name).stringValue() : null;
    }

    /** How many records a GAP's body says are lost; null when that is not known. */
    static Long lost(String body) {
        JsonNode count = MAPPER.readTree(body).path("count");
        return count.isNumber() ? count.asLong() : null;
    }

    private static ObjectNode content(AuditRecord r) {
        Map<String, Object> fields = new TreeMap<>();
        fields.put("action", r.action());
        fields.put("affectedCount", r.affectedCount());
        fields.put("clusterId", text(r.clusterId()));
        fields.put("clusterName", r.clusterName());
        fields.put("dryRun", r.dryRun());
        fields.put("error", r.error());
        fields.put("id", r.id());
        fields.put("nodeId", text(r.nodeId()));
        fields.put("outcome", r.outcome());
        fields.put("parentId", r.parentId());
        fields.put("requestId", r.requestId());
        fields.put("sourceIp", r.sourceIp());
        fields.put("targetName", r.targetName());
        fields.put("targetType", r.targetType());
        fields.put("ts", r.ts().toString());
        fields.put("userId", text(r.userId()));
        fields.put("username", r.username());
        ObjectNode node = MAPPER.valueToTree(fields);
        node.set("params", embedded(r.params()));
        node.set("outcomeDetail", embedded(r.outcomeDetail()));
        return node;
    }

    private static String text(Object o) {
        return o == null ? null : o.toString();
    }

    private static JsonNode embedded(String json) {
        return json == null ? MAPPER.nullNode() : MAPPER.readTree(json);
    }

    private static String sortedText(JsonNode node) {
        return MAPPER.writeValueAsString(sorted(node));
    }

    private static JsonNode sorted(JsonNode node) {
        if (node.isObject()) {
            TreeMap<String, JsonNode> byName = new TreeMap<>();
            node.properties().forEach(e -> byName.put(e.getKey(), sorted(e.getValue())));
            ObjectNode out = MAPPER.createObjectNode();
            byName.forEach(out::set);
            return out;
        }
        if (node.isArray()) {
            var out = MAPPER.createArrayNode();
            node.forEach(item -> out.add(sorted(item)));
            return out;
        }
        return node;
    }
}
