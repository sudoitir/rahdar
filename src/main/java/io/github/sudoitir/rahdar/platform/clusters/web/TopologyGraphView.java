package io.github.sudoitir.rahdar.platform.clusters.web;

import static io.swagger.v3.oas.annotations.media.Schema.RequiredMode.REQUIRED;

import com.fasterxml.jackson.annotation.JsonValue;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;

/**
 * {@code GET /clusters/{id}/topology/graph}: one neutral picture of a cluster, derived once on the server for every
 * system, so the diagram, the panel, the table and the MCP tool state the same facts. Every field is always present;
 * an absent value is {@code null}, never omitted.
 *
 * <p>{@code tone} is {@code ok} only when the system said so: a state nobody read is {@code unknown}. A number the
 * system does not report is {@code null} with a reason, never zero.
 */
public record TopologyGraphView(
        @Schema(requiredMode = REQUIRED, description = "The broker system: artemis, kafka or rabbitmq")
        String system,

        @Schema(requiredMode = REQUIRED) Instant observedAt,

        @Schema(
                requiredMode = REQUIRED,
                description = "A hash of node ids, states and edge tones; equal means the canvas skips a re-layout")
        String signature,

        @Schema(requiredMode = REQUIRED, description = "False when a cap or an unreachable node limits what was read")
        boolean complete,

        @Schema(nullable = true) String incompleteReason,
        @Schema(requiredMode = REQUIRED) List<String> notes,
        @Schema(requiredMode = REQUIRED) List<TopologyWithheld> withheld,
        @Schema(requiredMode = REQUIRED) TopologyStrip strip,

        @Schema(requiredMode = REQUIRED, description = "The fact columns of the table twin")
        List<TopologyColumn> columns,

        @Schema(requiredMode = REQUIRED) List<TopologyGroup> groups,
        @Schema(requiredMode = REQUIRED) List<TopologyNode> nodes,
        @Schema(requiredMode = REQUIRED) List<TopologyEdge> edges,

        @Schema(requiredMode = REQUIRED, description = "Edges left out by a cap; exact")
        int omittedEdges,

        @Schema(requiredMode = REQUIRED) List<TopologyAttention> attention) {

    /** One enum for the strip, groups, nodes, edges and attention rows. */
    public enum TopologyTone {
        OK("ok"),
        WARN("warn"),
        DANGER("danger"),
        UNKNOWN("unknown");

        private final String wire;

        TopologyTone(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    /** How the web formats a number: bytes in IEC, a ratio as a percent, seconds as a duration. */
    public enum TopologyUnit {
        BYTES("bytes"),
        COUNT("count"),
        RATIO("ratio"),
        SECONDS("seconds"),
        RECORDS("records");

        private final String wire;

        TopologyUnit(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    /** The table's column kinds. */
    public enum TopologyFactKind {
        TEXT("text"),
        IDENTIFIER("identifier"),
        CODE("code"),
        TIME("time"),
        STATUS("status");

        private final String wire;

        TopologyFactKind(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    public enum TopologyPriority {
        ESSENTIAL("essential"),
        HIGH("high"),
        NORMAL("normal"),
        LOW("low");

        private final String wire;

        TopologyPriority(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    public enum TopologyGroupKind {
        PAIR("pair"),
        RACK("rack"),
        QUORUM("quorum"),
        CLUSTER("cluster"),
        EXTERNAL("external");

        private final String wire;

        TopologyGroupKind(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    public enum TopologyNodeKind {
        BROKER("broker"),
        CONTROLLER("controller"),
        BROKER_CONTROLLER("broker+controller"),
        EXTERNAL("external");

        private final String wire;

        TopologyNodeKind(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    /** The shape of the mark a box draws; the layout keys on this, not on tone. */
    public enum TopologyMark {
        LIVE("live"),
        STANDBY("standby"),
        BEHIND("behind"),
        DOWN("down"),
        UNMANAGED("unmanaged"),
        SPLIT("split");

        private final String wire;

        TopologyMark(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    public enum TopologyMeasureKey {
        MEMORY("memory"),
        DISK("disk"),
        FDS("fds"),
        CONNECTIONS("connections"),
        UPTIME("uptime"),
        LEADERS("leaders"),
        REPLICAS("replicas"),
        OUT_OF_SYNC("outOfSync"),
        VOTER_LAG("voterLag");

        private final String wire;

        TopologyMeasureKey(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    /** Which way a measure's limit bites. */
    public enum TopologyLimitKind {
        CEILING("ceiling"),
        FLOOR("floor");

        private final String wire;

        TopologyLimitKind(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    public enum TopologyActionKey {
        ADD_MANAGEMENT_URL("addManagementUrl");

        private final String wire;

        TopologyActionKey(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    public enum TopologyEdgeKind {
        REPLICATION("replication"),
        CO_REPLICATION("co-replication"),
        PARTITION("partition"),
        FEDERATION("federation"),
        SHOVEL("shovel"),
        NETWORK("network");

        private final String wire;

        TopologyEdgeKind(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    public enum TopologyWithheldWhat {
        TOPIC_NAMES("topicNames");

        private final String wire;

        TopologyWithheldWhat(String wire) {
            this.wire = wire;
        }

        @JsonValue
        public String wire() {
            return wire;
        }
    }

    /** Something held back from this caller, and the permission that would show it. */
    public record TopologyWithheld(
            @Schema(requiredMode = REQUIRED) TopologyWithheldWhat what,
            @Schema(requiredMode = REQUIRED) String permission,
            @Schema(requiredMode = REQUIRED) String words) {}

    /** The health strip: the cluster's verdict and the counts under it. */
    public record TopologyStrip(
            @Schema(requiredMode = REQUIRED) TopologyTone tone,

            @Schema(requiredMode = REQUIRED, description = "Nodes that answered")
            int answered,

            @Schema(requiredMode = REQUIRED, description = "Nodes the cluster is known to have")
            int total,

            @Schema(requiredMode = REQUIRED) List<TopologyStripItem> items) {}

    public record TopologyStripItem(
            @Schema(requiredMode = REQUIRED) String key,
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(nullable = true) Double value,
            @Schema(nullable = true) TopologyUnit unit,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "True when the value is a floor, such as at least 2,000 topics")
            boolean atLeast,

            @Schema(requiredMode = REQUIRED) TopologyTone tone,
            @Schema(nullable = true) String reason) {}

    public record TopologyColumn(
            @Schema(requiredMode = REQUIRED) String key,
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(requiredMode = REQUIRED) TopologyFactKind kind,
            @Schema(requiredMode = REQUIRED) TopologyPriority priority) {}

    /** A frame around nodes; the first group of a node places it in a column. */
    public record TopologyGroup(
            @Schema(requiredMode = REQUIRED, description = "<kind>:<name>")
            String id,

            @Schema(requiredMode = REQUIRED) TopologyGroupKind kind,
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(requiredMode = REQUIRED) TopologyTone tone,
            @Schema(nullable = true) String words,
            @Schema(nullable = true) TopologyQuorum quorum) {}

    public record TopologyQuorum(
            @Schema(nullable = true) String leader,
            @Schema(nullable = true) Boolean majority,
            @Schema(nullable = true) String reason) {}

    public record TopologyNode(
            @Schema(requiredMode = REQUIRED, description = "<system>:<kind>:<native id>, unique in the graph")
            String id,

            @Schema(requiredMode = REQUIRED) String name,
            @Schema(requiredMode = REQUIRED) TopologyNodeKind kind,
            @Schema(requiredMode = REQUIRED) String role,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The first places the node in a column; the others only draw frames")
            List<String> groupIds,

            @Schema(nullable = true) TopologyMark mark,
            @Schema(requiredMode = REQUIRED) TopologyTone tone,

            @Schema(requiredMode = REQUIRED, description = "Words, always set")
            String state,

            @Schema(nullable = true) String reason,

            @Schema(requiredMode = REQUIRED, description = "In order of importance; a box shows the first three")
            List<TopologyMeasure> measures,

            @Schema(requiredMode = REQUIRED) List<TopologyFact> facts,

            @Schema(requiredMode = REQUIRED, description = "Paths relative to the cluster")
            List<TopologyLink> links,

            @Schema(requiredMode = REQUIRED) List<TopologyAction> actions,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "The node ids the marks slot is given; empty for Kafka, RabbitMQ and externals")
            List<String> endpointIds) {}

    public record TopologyMeasure(
            @Schema(requiredMode = REQUIRED) TopologyMeasureKey key,
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(nullable = true) Double value,
            @Schema(nullable = true) Double limit,

            @Schema(
                    requiredMode = REQUIRED,
                    description = "Which way the limit bites: a ceiling is bad when the value goes above it, a floor"
                            + " when it falls below it")
            TopologyLimitKind limitKind,

            @Schema(requiredMode = REQUIRED) TopologyUnit unit,
            @Schema(requiredMode = REQUIRED) boolean atLeast,

            @Schema(
                    nullable = true,
                    description = "Why the value is null; absent when the value is simply not reported")
            String reason) {

        /** A measure whose limit, when it has one, is a ceiling. */
        public TopologyMeasure(
                TopologyMeasureKey key,
                String label,
                Double value,
                Double limit,
                TopologyUnit unit,
                boolean atLeast,
                String reason) {
            this(key, label, value, limit, TopologyLimitKind.CEILING, unit, atLeast, reason);
        }
    }

    public record TopologyFact(
            @Schema(requiredMode = REQUIRED) String key,
            @Schema(requiredMode = REQUIRED) String label,
            @Schema(nullable = true) String value,

            @Schema(
                    types = {"string", "number", "null"},
                    description = "A string or a number the table sorts on, such as a raw timestamp")
            Object sort,

            @Schema(requiredMode = REQUIRED) TopologyFactKind kind,
            @Schema(nullable = true) String hint) {}

    public record TopologyLink(
            @Schema(requiredMode = REQUIRED) String label,

            @Schema(requiredMode = REQUIRED, description = "Relative to the cluster, such as kafka/brokers/2/config")
            String path) {}

    public record TopologyAction(
            @Schema(requiredMode = REQUIRED) TopologyActionKey key,
            @Schema(requiredMode = REQUIRED) String label) {}

    public record TopologyEdge(
            @Schema(requiredMode = REQUIRED, description = "<kind>:<from>|<to>, endpoints sorted when not directed")
            String id,

            @Schema(requiredMode = REQUIRED) String from,
            @Schema(requiredMode = REQUIRED) String to,
            @Schema(requiredMode = REQUIRED) TopologyEdgeKind kind,
            @Schema(requiredMode = REQUIRED) TopologyTone tone,
            @Schema(requiredMode = REQUIRED) String words,
            @Schema(nullable = true, description = "Exact") Integer count,
            @Schema(requiredMode = REQUIRED) boolean broken,
            @Schema(requiredMode = REQUIRED) boolean directed) {}

    public record TopologyAttention(
            @Schema(requiredMode = REQUIRED) String id,
            @Schema(requiredMode = REQUIRED) String subject,
            @Schema(requiredMode = REQUIRED) String words,
            @Schema(requiredMode = REQUIRED) TopologyTone tone,
            @Schema(nullable = true) String path) {}
}
