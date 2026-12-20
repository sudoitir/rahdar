package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessage;
import java.time.Instant;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Evaluates the residual half of a split {@code WHERE} clause — everything the
 * broker's selector cannot do — against a message the broker already returned
 * (ADR-0058 D4). This is the only part of a query that costs anything, which is why
 * the plan tells the operator it is there before the query runs.
 *
 * <p>Comparison follows SQL's three-valued logic, through {@code NOT}, {@code AND} and {@code OR}: a comparison
 * against an absent value is unknown, {@code NOT} of unknown is unknown, and only a row whose whole predicate is
 * true is selected. That matches how the broker's own selector behaves, so a predicate does
 * not change meaning depending on which side of the split it landed on.
 */
@Component
public class MessagePredicate {

    /** The partition column's name on a row: a log row carries its partition among its properties. */
    public static final String PARTITION_PROPERTY = "partition";

    private final JsonMapper json = JsonMapper.builder().build();

    /**
     * What a residual predicate can see beyond the message itself: the target it was
     * read from, and the broker-time "now" a relative window resolves against.
     */
    public record EvalContext(
            String subscription,
            String destination,
            String node,
            Instant now,
            String key,
            Integer partition,
            String cluster,
            String system,
            LogFields log) {

        /** A context with no per-record log fields: a message that is not read from a log, or one set per record. */
        public EvalContext(
                String subscription,
                String destination,
                String node,
                Instant now,
                String key,
                Integer partition,
                String cluster,
                String system) {
            this(subscription, destination, node, now, key, partition, cluster, system, null);
        }

        /** The same context for one record of a log: its key, partition and offset, which are never properties. */
        EvalContext withLog(LogFields fields) {
            return new EvalContext(subscription, destination, node, now, key, partition, cluster, system, fields);
        }

        /** A context for a log record that is read outside a search: it names no cluster. */
        public EvalContext(
                String subscription, String destination, String node, Instant now, String key, Integer partition) {
            this(subscription, destination, node, now, key, partition, null, null);
        }

        /** A context for a message that is not a log record: it has no key and no partition. */
        public EvalContext(String subscription, String destination, String node, Instant now) {
            this(subscription, destination, node, now, null, null);
        }
    }

    /**
     * What a search's log read knows about one record besides the message: its key, its partition (null on a log
     * that has none) and its offset. The key, partition and offset columns read these and nothing else, so a
     * property that happens to share a name never stands in for them and a property filter cannot recover the key.
     */
    public record LogFields(String key, Integer partition, Long offset) {}

    /** {@link #compile} for a read of a log: the test takes each record's {@link LogFields}, null for a queue message. */
    public java.util.function.BiPredicate<BrowsedMessage, LogFields> compileLog(
            Predicate predicate, EvalContext context) {
        if (predicate == null) {
            return (message, fields) -> true;
        }
        return (message, fields) -> matches(predicate, message, fields == null ? context : context.withLog(fields));
    }

    public java.util.function.Predicate<BrowsedMessage> compile(Predicate predicate, EvalContext context) {
        if (predicate == null) {
            return message -> true;
        }
        return message -> matches(predicate, message, context);
    }

    public boolean matches(Predicate predicate, BrowsedMessage message, EvalContext context) {
        return evaluate(predicate, message, context) == Truth.TRUE;
    }

    /** The predicate over SQL's three truth values: a row is selected only when this is {@link Truth#TRUE}. */
    public Truth evaluate(Predicate predicate, BrowsedMessage message, EvalContext context) {
        return switch (predicate) {
            case Predicate.And(var parts) ->
                parts.stream().map(p -> evaluate(p, message, context)).reduce(Truth.TRUE, Truth::and);
            case Predicate.Or(var parts) ->
                parts.stream().map(p -> evaluate(p, message, context)).reduce(Truth.FALSE, Truth::or);
            case Predicate.Not(var inner) -> evaluate(inner, message, context).not();
            case Predicate.Compare compare -> compare(compare, message, context);
            case Predicate.In in -> in(in, message, context);
            case Predicate.IsNull(var term, var negated) ->
                Truth.of(resolve(term, message, context) == null).negatedIf(negated);
            case Predicate.Like like -> like(like, message, context);
            case Predicate.Between between -> between(between, message, context);
            // Unreachable: the planner refuses MATCH() against a live broker before a
            // message is ever read. Answering false here would silently drop rows; a
            // failure says which layer let it through.
            case Predicate.Match _ ->
                throw new IllegalStateException("MATCH() cannot be evaluated against a broker message");
        };
    }

    // ---- predicate kinds -----------------------------------------------

    private Truth compare(Predicate.Compare compare, BrowsedMessage message, EvalContext context) {
        Object left = resolve(compare.term(), message, context);
        if (left == null) {
            return Truth.UNKNOWN;
        }
        Integer order = order(left, compare.value(), context);
        if (order == null) {
            return Truth.UNKNOWN;
        }
        return Truth.of(
                switch (compare.op()) {
                    case EQ -> order == 0;
                    case NE -> order != 0;
                    case LT -> order < 0;
                    case LTE -> order <= 0;
                    case GT -> order > 0;
                    case GTE -> order >= 0;
                });
    }

    /** {@code x IN (a, b)} is {@code x = a OR x = b}: true on a hit, unknown when a value could not be compared. */
    private Truth in(Predicate.In in, BrowsedMessage message, EvalContext context) {
        Object left = resolve(in.term(), message, context);
        if (left == null) {
            return Truth.UNKNOWN;
        }
        Truth found = Truth.FALSE;
        for (Literal value : in.values()) {
            Integer order = order(left, value, context);
            found = found.or(order == null ? Truth.UNKNOWN : Truth.of(order == 0));
        }
        return found.negatedIf(in.negated());
    }

    private Truth between(Predicate.Between between, BrowsedMessage message, EvalContext context) {
        Object left = resolve(between.term(), message, context);
        if (left == null) {
            return Truth.UNKNOWN;
        }
        Integer low = order(left, between.low(), context);
        Integer high = order(left, between.high(), context);
        Truth aboveLow = low == null ? Truth.UNKNOWN : Truth.of(low >= 0);
        Truth belowHigh = high == null ? Truth.UNKNOWN : Truth.of(high <= 0);
        return aboveLow.and(belowHigh).negatedIf(between.negated());
    }

    private Truth like(Predicate.Like like, BrowsedMessage message, EvalContext context) {
        Object left = resolve(like.term(), message, context);
        if (left == null) {
            return Truth.UNKNOWN;
        }
        int flags = like.caseInsensitive() ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0;
        Pattern pattern = Pattern.compile(likeToRegex(like.pattern(), like.escape()), flags | Pattern.DOTALL);
        return Truth.of(pattern.matcher(String.valueOf(left)).matches()).negatedIf(like.negated());
    }

    /**
     * SQL {@code LIKE} to a regex: {@code %} is any run, {@code _} is one character,
     * everything else is a literal. Every other character is quoted, so a pattern
     * carrying regex metacharacters matches them literally rather than becoming a
     * different pattern than the operator wrote.
     */
    public static String likeToRegex(String pattern, Character escape) {
        StringBuilder out = new StringBuilder();
        boolean escaped = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (escaped) {
                out.append(Pattern.quote(String.valueOf(c)));
                escaped = false;
            } else if (escape != null && c == escape) {
                escaped = true;
            } else if (c == '%') {
                out.append(".*");
            } else if (c == '_') {
                out.append('.');
            } else {
                out.append(Pattern.quote(String.valueOf(c)));
            }
        }
        if (escaped) {
            // A trailing escape character escapes nothing; treat it as a literal
            // rather than dropping it, so the pattern still means what it looks like.
            out.append(Pattern.quote(String.valueOf(escape)));
        }
        return out.toString();
    }

    // ---- term resolution -----------------------------------------------

    /** The message's value for a term, or null when it has none. */
    public Object resolve(Term term, BrowsedMessage message, EvalContext context) {
        return switch (term) {
            case Term.ColumnTerm(var column) -> column(column, message, context);
            case Term.PropertyTerm(var name) -> property(name, message);
            case Term.JsonTerm(var path) -> jsonPath(path, message);
            case Term.MatchRank _ -> null;
            case Term.CaseFold(var operand, var upper) -> {
                Object inner = resolve(operand, message, context);
                if (inner == null) {
                    yield null;
                }
                String text = String.valueOf(inner);
                yield upper ? text.toUpperCase(Locale.ROOT) : text.toLowerCase(Locale.ROOT);
            }
        };
    }

    private Object column(Column column, BrowsedMessage message, EvalContext context) {
        return switch (column) {
            case MESSAGE_ID -> message.messageId();
            case SUBSCRIPTION -> context.subscription();
            case DESTINATION -> context.destination();
            case NODE -> context.node();
            case PRIORITY -> (long) message.priority();
            case DURABLE -> message.durable();
            case TIMESTAMP -> message.timestamp();
            case EXPIRATION -> message.expiration();
            case SIZE -> message.size();
            case JMS_TYPE -> message.contentType();
            case CORRELATION_ID -> message.correlationId();
            case GROUP_ID -> message.groupId();
            case USER_ID -> message.userId();
            case MESSAGE_TYPE -> (long) message.type();
            case REPLY_TO -> message.replyTo();
            case BODY -> message.body();
            case KEY ->
                context.key() != null
                        ? context.key()
                        : context.log() == null ? null : context.log().key();
            case PARTITION ->
                context.partition() != null
                        ? (Object) (long) context.partition()
                        : context.log() == null || context.log().partition() == null
                                ? null
                                : (Object) (long) context.log().partition();
            case OFFSET ->
                context.partition() != null
                        ? message.messageId()
                        : context.log() == null ? null : context.log().offset();
            // An observation column has no meaning against a live broker; the planner
            // rejects the query before it gets here, so this is a backstop.
            case OBSERVED_AT, LAST_SEEN_AT, ORIGIN, ORIG_DESTINATION, SOURCE_MESSAGE_ID -> null;
            case CLUSTER -> context.cluster();
            case SYSTEM -> context.system();
            // A system's own columns are stamped on the message by that system's read; a row without one has none.
            case TIMESTAMP_TYPE, EXCHANGE, ROUTING_KEY ->
                message.stringProperties().get(column.sqlName());
        };
    }

    private Object property(String name, BrowsedMessage message) {
        if (message.stringProperties().containsKey(name)) {
            return message.stringProperties().get(name);
        }
        if (message.longProperties().containsKey(name)) {
            return message.longProperties().get(name);
        }
        if (message.intProperties().containsKey(name)) {
            return message.intProperties().get(name);
        }
        if (message.doubleProperties().containsKey(name)) {
            return message.doubleProperties().get(name);
        }
        if (message.booleanProperties().containsKey(name)) {
            return message.booleanProperties().get(name);
        }
        return null;
    }

    /** {@code body->>'a.b'} — dotted keys (an array's by index), text out, null when the body is not JSON. */
    private Object jsonPath(String path, BrowsedMessage message) {
        String body = message.body();
        if (body == null || body.isBlank()) {
            return null;
        }
        JsonNode node;
        try {
            node = json.readTree(body);
        } catch (JacksonException _) {
            return null;
        }
        for (String key : path.split("\\.")) {
            if (node == null) {
                return null;
            }
            // An array steps by index, as Postgres' #>> does over the index, so one path reads both sources.
            node = node.isArray() && key.matches("\\d{1,9}") ? node.get(Integer.parseInt(key)) : node.get(key);
        }
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isValueNode() ? node.asString() : node.toString();
    }

    // ---- comparison ----------------------------------------------------

    /**
     * Orders a resolved value against a literal, or null when they are not
     * comparable — which, like an absent value, means the row is not selected.
     */
    private Integer order(Object left, Literal right, EvalContext context) {
        return switch (right) {
            case Literal.Str(var value) ->
                left instanceof Boolean ? null : String.valueOf(left).compareTo(value);
            case Literal.Num num -> {
                Double value = asNumber(left);
                yield value == null ? null : Double.compare(value, num.value());
            }
            case Literal.Bool(var value) -> left instanceof Boolean b ? Boolean.compare(b, value) : null;
            case Literal.RelativeTime(var before) -> {
                Double value = asNumber(left);
                yield value == null
                        ? null
                        : Double.compare(
                                value, (double) context.now().minus(before).toEpochMilli());
            }
        };
    }

    private Double asNumber(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value instanceof String text) {
            try {
                return Double.valueOf(text);
            } catch (NumberFormatException _) {
                return null;
            }
        }
        return null;
    }
}
