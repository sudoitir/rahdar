package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.QueryAst.Source;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Everything the executors need, and everything the operator is shown before the
 * query runs (ADR-0058 D6). A plan contacts no broker: it is built from
 * {@code subscription_snapshot} and the measured clock offsets, so it is cheap enough to
 * recompute on every keystroke.
 */
public record QueryPlan(
        QueryAst ast,
        Source resolvedSource,
        List<Target> targets,
        String selector,
        boolean requiresScan,
        List<String> pushedDown,
        List<String> scanned,
        long estimatedMessagesExamined,
        int effectiveLimit,
        /**
         * Whether every target of this query is captured on the node it will be read
         * from (ADR-0062). It is what lets the console make the stronger claim — "this
         * is everything the address routed" — and, when false, what stops it making
         * that claim for a result that is partly sampled.
         */
        boolean captured,
        List<Notice> notices) {

    /**
     * One subscription on one node. {@code brokerNow} is Rahdar's now shifted onto that
     * node's clock, so a relative window is expressed in the time the broker stamped
     * its own messages with (ADR-0053).
     */
    public record Target(
            UUID nodeId,
            String nodeName,
            String subscription,
            String destination,
            String routingType,
            Long messageCount,
            Instant brokerNow,
            boolean clockOffsetKnown,
            /**
             * The log this target reads, as a resource id text, on a system that keeps messages in logs (Kafka,
             * RabbitMQ streams); null for a queue read through the broker's selector.
             */
            String log) {

        /** A queue on a node, read through the broker's selector. */
        public Target(
                UUID nodeId,
                String nodeName,
                String subscription,
                String destination,
                String routingType,
                Long messageCount,
                Instant brokerNow,
                boolean clockOffsetKnown) {
            this(
                    nodeId,
                    nodeName,
                    subscription,
                    destination,
                    routingType,
                    messageCount,
                    brokerNow,
                    clockOffsetKnown,
                    null);
        }

        public boolean isLog() {
            return log != null;
        }
    }

    /**
     * Something true about this plan the operator has to be told. A notice is never a
     * reason to hide a result — it is the reason a result is not what it looks like.
     */
    public record Notice(Kind kind, String subject, String detail) {

        /** A notice that is about the query as a whole, not about one queue. */
        public Notice(Kind kind, String detail) {
            this(kind, null, detail);
        }

        public enum Kind {
            /** The FROM pattern matched no subscription at all — distinct from an empty result. */
            NO_SUBSCRIPTION_MATCHED,
            /**
             * The pattern matched more subscriptions than the target cap allows, so only
             * some of them were read. The opposite of NO_SUBSCRIPTION_MATCHED: there were
             * too many, not none, and conflating the two inverts the fix.
             */
            TARGET_CAPPED,
            /** A subscription matched the pattern but the caller cannot read it. */
            EXCLUDED_BY_PERMISSION,
            /** A relative window could not be normalised for a node's clock. */
            CLOCK_OFFSET_UNKNOWN,
            /** The index cannot answer for part of the requested window or subscription set. */
            INDEX_COVERAGE_GAP,
            /** The query asks the live broker for a column only the index has. */
            INDEX_ONLY_COLUMN,
            /**
             * A body predicate was evaluated against a body the management channel
             * truncated, so a match may have been missed. Not a warning about style —
             * a statement that the result may be a false negative.
             */
            BODY_TRUNCATED,
            /** A node's browse changed channel mid-query, so fidelity is not uniform. */
            CHANNEL_CHANGED,
            /**
             * The rows come from a divert, which copies at address routing and before
             * multicast fan-out (ADR-0062 D3). They are what the address routed; which
             * of its bound queues received them is not recorded and cannot be.
             */
            DESTINATION_SCOPED_CAPTURE,
            /**
             * Capture is not running on every node this query reads from, so the
             * result is complete for some nodes and sampled — or absent — for others.
             * The notice names them, because an average over nodes is a lie about all
             * of them.
             */
            CAPTURE_NODE_GAP,
            /**
             * The query compares a field the index stores masked (ADR-0075 D4), so the predicate matches
             * masked text and cannot find an original value. The live broker holds the originals.
             */
            MASKED_AT_REST,
            /**
             * The pattern matched queues that can only be consumed, which would take their messages, so they
             * were not read. The notice names them.
             */
            NOT_BROWSABLE,
            /**
             * An ActiveMQ Classic queue holds more than the broker returns to one browse, so a search that reads the
             * live queue sees only the first window of it. Capture reads all of it.
             */
            BROWSE_WINDOW,
            /** A capture on this system cannot copy what is published to the default exchange straight to a queue. */
            DEFAULT_EXCHANGE,
            /** A stream seeks by whole seconds, so it was read from the second before the start time. */
            TIME_SECOND,
            /** A topic with no time bound holds more records than the scan cap, so the newest may not be reached. */
            SCAN_LARGE_TOPIC,
            /**
             * The query names key, partition or offset, and this cluster's messages lack some of them, so they are
             * NULL here: a comparison excludes the row and IS NULL keeps it.
             */
            LOG_COLUMN_ABSENT
        }
    }

    public boolean hasTargets() {
        return !targets.isEmpty();
    }
}
