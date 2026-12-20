package io.github.sudoitir.rahdar.feature.messages;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The fixed set of columns the SQL Console dialect understands (ADR-0058 D1/D2).
 * This catalogue <em>is</em> the whitelist: a column that is not here cannot be
 * queried, cannot reach a selector, and cannot reach a JDBC statement.
 *
 * <p>Each column declares where its predicate can be evaluated, which is the
 * decision the whole feature's cost model rests on:
 *
 * <ul>
 *   <li>{@link Evaluation#TARGET} — it describes <em>which</em> queue or node, so it
 *       filters the target list during planning and costs nothing at all.
 *   <li>{@link Evaluation#PUSHDOWN} — the broker's JMS selector can evaluate it, so
 *       the broker filters and returns fewer messages. Also free.
 *   <li>{@link Evaluation#SCAN} — nothing but Rahdar can evaluate it, so every
 *       message the broker returned has to be examined. This is the only class that
 *       costs anything, and the operator is told before the query runs.
 * </ul>
 */
public final class ColumnCatalogue {

    private ColumnCatalogue() {}

    public enum Type {
        STRING,
        NUMBER,
        BOOLEAN,
        TIMESTAMP
    }

    public enum Evaluation {
        TARGET,
        PUSHDOWN,
        SCAN
    }

    /**
     * A catalogue column. {@code selectorId} is the identifier Artemis' selector
     * parser knows it by, and is null for everything not pushdown-eligible.
     *
     * <p>{@code indexOnly} columns describe an observation rather than a message, so
     * they have no meaning against a live broker and are rejected there rather than
     * silently returning null.
     */
    public enum Column {
        MESSAGE_ID(
                "messageId", Type.STRING, Evaluation.SCAN, null, false, "The broker-assigned message id. Node-local."),
        SUBSCRIPTION(
                "subscription", Type.STRING, Evaluation.TARGET, null, false, "The subscription the message is on."),
        DESTINATION(
                "destination",
                Type.STRING,
                Evaluation.TARGET,
                null,
                false,
                "The destination the subscription is bound to."),
        NODE("node", Type.STRING, Evaluation.TARGET, null, false, "The broker node holding the message."),
        PRIORITY("priority", Type.NUMBER, Evaluation.PUSHDOWN, "JMSPriority", false, "JMS priority, 0-9."),
        DURABLE(
                "durable",
                Type.BOOLEAN,
                Evaluation.PUSHDOWN,
                "AMQDurable",
                false,
                "Whether the message is persistent."),
        TIMESTAMP(
                "timestamp",
                Type.TIMESTAMP,
                Evaluation.PUSHDOWN,
                "AMQTimestamp",
                false,
                "When the broker took the message."),
        EXPIRATION(
                "expiration",
                Type.TIMESTAMP,
                Evaluation.PUSHDOWN,
                "JMSExpiration",
                false,
                "When the message expires; 0 means never."),
        SIZE("size", Type.NUMBER, Evaluation.PUSHDOWN, "AMQSize", false, "Encoded size in bytes."),
        JMS_TYPE("jmsType", Type.STRING, Evaluation.PUSHDOWN, "JMSType", false, "The JMSType header."),
        CORRELATION_ID(
                "correlationId", Type.STRING, Evaluation.PUSHDOWN, "JMSCorrelationID", false, "The correlation id."),
        GROUP_ID("groupId", Type.STRING, Evaluation.PUSHDOWN, "AMQGroupID", false, "The message group id."),
        USER_ID("userId", Type.STRING, Evaluation.PUSHDOWN, "AMQUserID", false, "The user id the producer set."),
        MESSAGE_TYPE("messageType", Type.NUMBER, Evaluation.SCAN, null, false, "The numeric core message type."),
        REPLY_TO(
                "replyTo",
                Type.STRING,
                Evaluation.SCAN,
                null,
                false,
                "The reply-to destination, when the message has one."),
        BODY(
                "body",
                Type.STRING,
                Evaluation.SCAN,
                null,
                false,
                "The message body as text. Every predicate over it is a scan."),
        KEY(
                "key",
                Type.STRING,
                Evaluation.SCAN,
                null,
                false,
                "Kafka only: the record's key as text. NULL on a queue, a stream or the index."),
        PARTITION(
                "partition",
                Type.NUMBER,
                Evaluation.SCAN,
                null,
                false,
                "Kafka only: the partition the record was read from. NULL on a queue, a stream or the index."),
        OFFSET(
                "offset",
                Type.NUMBER,
                Evaluation.SCAN,
                null,
                false,
                "Kafka and RabbitMQ streams: the record's offset in its log. NULL on a queue or the index."),
        OBSERVED_AT(
                "observedAt",
                Type.TIMESTAMP,
                Evaluation.SCAN,
                null,
                true,
                "When the index first observed the message."),
        LAST_SEEN_AT(
                "lastSeenAt",
                Type.TIMESTAMP,
                Evaluation.SCAN,
                null,
                true,
                "When the index last still saw it on its subscription."),
        ORIGIN(
                "origin",
                Type.STRING,
                Evaluation.SCAN,
                null,
                true,
                "SAMPLED or CAPTURED. A sampled row says a poll saw the message; a captured one says"
                        + " the destination routed it."),
        ORIG_DESTINATION(
                "orig_destination",
                Type.STRING,
                Evaluation.SCAN,
                null,
                true,
                "The destination the broker said a captured copy came from, when it said so."),
        SOURCE_MESSAGE_ID(
                "sourceMessageId",
                Type.STRING,
                Evaluation.SCAN,
                null,
                true,
                "A captured message's id on its source subscription. Null when the broker did not copy it."),
        CLUSTER(
                "cluster",
                Type.STRING,
                Evaluation.TARGET,
                null,
                false,
                "The cluster the message is on. Compared with =, <>, IN and NOT IN; chosen before any broker is read."),
        SYSTEM(
                "system",
                Type.STRING,
                Evaluation.TARGET,
                null,
                false,
                "The messaging system of the cluster: kafka, artemis, activemq or rabbitmq."),
        TIMESTAMP_TYPE(
                "timestamp_type",
                Type.STRING,
                Evaluation.SCAN,
                null,
                false,
                "Kafka only: whether the record's time is create_time or log_append_time."),
        EXCHANGE(
                "exchange",
                Type.STRING,
                Evaluation.SCAN,
                null,
                false,
                "RabbitMQ only: the exchange it was published to."),
        ROUTING_KEY(
                "routing_key",
                Type.STRING,
                Evaluation.SCAN,
                null,
                false,
                "RabbitMQ only: the routing key it was published with.");

        private final String sqlName;
        private final Type type;
        private final Evaluation evaluation;
        private final String selectorId;
        private final boolean indexOnly;
        private final String description;

        Column(
                String sqlName,
                Type type,
                Evaluation evaluation,
                String selectorId,
                boolean indexOnly,
                String description) {
            this.sqlName = sqlName;
            this.type = type;
            this.evaluation = evaluation;
            this.selectorId = selectorId;
            this.indexOnly = indexOnly;
            this.description = description;
        }

        public String sqlName() {
            return sqlName;
        }

        public Type type() {
            return type;
        }

        public Evaluation evaluation() {
            return evaluation;
        }

        public String selectorId() {
            return selectorId;
        }

        public boolean indexOnly() {
            return indexOnly;
        }

        public String description() {
            return description;
        }

        /** Whether only a partitioned log has this column: a queue's messages have no key, partition or offset. */
        public boolean logOnly() {
            return this == KEY || this == PARTITION || this == OFFSET;
        }

        /** Whether a log's browse and tail filter may use this column (ADR-0241). */
        public boolean onLog() {
            return logOnly() || this == BODY || this == TIMESTAMP || this == SIZE || this == MESSAGE_ID;
        }
    }

    /** Functions the dialect accepts. Anything else is rejected by name (D2). */
    public static final List<String> ALLOWED_FUNCTIONS = List.of("now", "lower", "upper");

    /** Aggregates the dialect recognises in order to refuse them: only {@code COUNT(*)} is accepted, and only in SELECT. */
    public static final List<String> AGGREGATE_FUNCTIONS = List.of("count", "sum", "avg", "min", "max");

    /** The column that names a cluster, as the operator writes it. */
    public static final String CLUSTER_COLUMN = "cluster";

    /** A column the planner resolves over the cluster set; it never reaches a broker or the index as text. */
    public static boolean isClusterLevel(Column column) {
        return column == Column.CLUSTER || column == Column.SYSTEM;
    }

    /** The prefix that addresses an application property: {@code props.tenant}. */
    public static final String PROPERTY_PREFIX = "props";

    private static final Map<String, Column> BY_NAME;

    static {
        Map<String, Column> m = new LinkedHashMap<>();
        for (Column c : Column.values()) {
            m.put(c.sqlName().toLowerCase(Locale.ROOT), c);
        }
        BY_NAME = Map.copyOf(m);
    }

    public static Optional<Column> find(String name) {
        return Optional.ofNullable(BY_NAME.get(name.toLowerCase(Locale.ROOT)));
    }

    public static List<Column> all() {
        return List.of(Column.values());
    }

    /**
     * The closest catalogue column to an unknown name, when one is close enough to
     * be worth offering: within two edits (a swap of neighbours counts as one) and
     * never the whole word, so an unrelated word does not produce a confident wrong guess.
     */
    public static Optional<Column> suggest(String unknown) {
        List<String> names = Arrays.stream(Column.values()).map(Column::sqlName).toList();
        return nearest(unknown, names).stream().findFirst().flatMap(ColumnCatalogue::find);
    }

    /** Near misses over names, nearest first, within a Damerau-Levenshtein distance of two (design 3.1). */
    public static List<String> nearest(String unknown, Collection<String> candidates) {
        String probe = unknown.toLowerCase(Locale.ROOT);
        return candidates.stream()
                .map(c -> Map.entry(c, damerau(probe, c.toLowerCase(Locale.ROOT))))
                .filter(e -> e.getValue() <= 2 && e.getValue() < Math.max(1, probe.length()))
                .sorted(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry::getKey))
                .map(Map.Entry::getKey)
                .toList();
    }

    public static Optional<String> suggestFunction(String unknown) {
        return nearest(unknown, ALLOWED_FUNCTIONS).stream().findFirst();
    }

    /** Optimal string alignment distance: insert, delete, substitute and swap two neighbours. */
    static int damerau(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            d[i][0] = i;
        }
        for (int j = 0; j <= b.length(); j++) {
            d[0][j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }
}
