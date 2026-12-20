package io.github.sudoitir.rahdar.kernel.plugin;

/**
 * The ids of the cluster features Rahdar's own modules declare (ADR-0258), in one place so a screen, a service entry and
 * a declaration name the same string. The system ids are the ones the broker SDK gives each system.
 */
public final class ClusterFeatureIds {

    public static final String ARTEMIS = "artemis";
    public static final String KAFKA = "kafka";
    public static final String RABBITMQ = "rabbitmq";
    public static final String ACTIVEMQ = "activemq";

    // A whole system: for what only that system's modules contribute, such as a form or a panel
    public static final String SYSTEM_ARTEMIS = "system.artemis";
    public static final String SYSTEM_KAFKA = "system.kafka";
    public static final String SYSTEM_RABBITMQ = "system.rabbitmq";
    public static final String SYSTEM_ACTIVEMQ = "system.activemq";
    public static final String SQL_INDEX = "sql.index";

    // Views
    public static final String RESOURCES_DESTINATIONS = "resources.destinations";
    public static final String RESOURCES_CONSUMERS = "resources.consumers";
    public static final String RESOURCES_CHANNELS = "resources.channels";
    public static final String RESOURCES_CONNECTIONS = "resources.connections";
    public static final String RESOURCES_PRODUCERS = "resources.producers";
    public static final String ARTEMIS_CONFIGURATION = "artemis.configuration";
    public static final String ARTEMIS_CONFIG_DIFF = "artemis.config-diff";
    public static final String ARTEMIS_SETUP_REVIEW = "artemis.setup-review";
    public static final String ROUTING = "routing";
    public static final String REQUEST_REPLY = "request-reply";
    public static final String EVENTS_LIVE = "events.live";
    public static final String DEAD_LETTERS = "dead-letters";
    public static final String TRANSFERS = "transfers";
    public static final String TRANSFERS_TO_QUEUES = "transfers.queues";
    public static final String FLOW_ARTEMIS_LINKS = "flow.artemis-links";
    public static final String KAFKA_GROUPS = "kafka.groups";
    public static final String KAFKA_REPLICATION = "kafka.replication";
    public static final String KAFKA_ACLS = "kafka.acls";
    public static final String KAFKA_TRANSACTIONS = "kafka.transactions";
    public static final String KAFKA_SCHEMAS = "kafka.schemas";
    public static final String KAFKA_QUOTAS = "kafka.quotas";
    public static final String KAFKA_QUOTAS_MANAGE = "kafka.quotas.manage";
    public static final String KAFKA_CONNECTORS = "kafka.connectors";
    public static final String KAFKA_CONNECTORS_MANAGE = "kafka.connectors.manage";
    public static final String RABBITMQ_BINDINGS = "rabbitmq.bindings";
    public static final String RABBITMQ_VHOSTS = "rabbitmq.vhosts";
    public static final String RABBITMQ_POLICIES = "rabbitmq.policies";
    public static final String RABBITMQ_PERMISSIONS = "rabbitmq.permissions";
    public static final String RABBITMQ_LINKS = "rabbitmq.links";

    // Actions, sections, options and columns
    public static final String SUBSCRIPTIONS_MANAGE = "subscriptions.manage";
    public static final String DESTINATIONS_MANAGE = "destinations.manage";
    public static final String MESSAGES_PURGE = "messages.purge";
    public static final String MESSAGES_BROWSE = "messages.browse";
    public static final String MESSAGES_SEND = "messages.send";
    public static final String MESSAGES_MOVE = "messages.move";
    public static final String MESSAGES_COPY = "messages.copy";
    public static final String MESSAGES_DELETE = "messages.delete";
    public static final String CONNECTIONS_CLOSE = "connections.close";
    public static final String ROUTING_MANAGE = "routing.manage";
    public static final String ARTEMIS_CONFIGURATION_APPLY = "artemis.configuration.apply";
    public static final String ARTEMIS_SLOW_CONSUMER_DETECTION = "artemis.slow-consumer-detection";
    public static final String KAFKA_REASSIGNMENT = "kafka.reassignment";
    public static final String KAFKA_PREFERRED_ELECTION = "kafka.preferred-election";
    public static final String KAFKA_QUORUM = "kafka.quorum";
    public static final String KAFKA_CONFIG_MANAGE = "kafka.config.manage";
    public static final String KAFKA_GROUPS_DELETE = "kafka.groups.delete";
    public static final String KAFKA_SHARE_GROUPS = "kafka.share-groups";
    public static final String KAFKA_STREAMS_GROUPS = "kafka.streams-groups";
    public static final String KAFKA_CONSUMER_PROTOCOL_GROUPS = "kafka.consumer-protocol-groups";
    public static final String KAFKA_ELIGIBLE_LEADERS = "kafka.eligible-leaders";
    public static final String KAFKA_FENCED_BROKERS = "kafka.fenced-brokers";
    public static final String KAFKA_TIERED_OFFSETS = "kafka.tiered-offsets";
    public static final String KAFKA_SCHEMAS_MANAGE = "kafka.schemas.manage";
    public static final String RABBITMQ_SHOVELS = "rabbitmq.shovels";
    public static final String RABBITMQ_FEDERATION = "rabbitmq.federation";
    public static final String RABBITMQ_STREAMS = "rabbitmq.streams";

    private ClusterFeatureIds() {}
}
