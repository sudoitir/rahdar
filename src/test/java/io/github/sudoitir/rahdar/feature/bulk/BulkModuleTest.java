package io.github.sudoitir.rahdar.feature.bulk;

import io.github.sudoitir.rahdar.platform.broker.BrokerConnections;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerMessages;
import io.github.sudoitir.rahdar.platform.broker.BrokerNotifications;
import io.github.sudoitir.rahdar.platform.broker.BrokerSessions;
import io.github.sudoitir.rahdar.platform.broker.BrokerSystems;
import io.github.sudoitir.rahdar.platform.broker.ConnectionSettingsSource;
import io.github.sudoitir.rahdar.platform.broker.DataPlaneCheck;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.NodeCallLimiter;
import io.github.sudoitir.rahdar.platform.broker.SystemExtensions;
import io.github.sudoitir.rahdar.platform.broker.WholeClusterOperations;
import io.github.sudoitir.rahdar.platform.clusters.BrokerCommands;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.NodeStateRecorder;
import io.github.sudoitir.rahdar.platform.clusters.ResourceTargets;
import io.github.sudoitir.rahdar.platform.governance.ClearViewAudit;
import io.github.sudoitir.rahdar.platform.governance.ContentPolicy;
import io.github.sudoitir.rahdar.platform.mcp.McpProperties;
import io.github.sudoitir.rahdar.platform.mcp.McpResources;
import io.github.sudoitir.rahdar.platform.scrape.DeadLetterCache;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshotUpsert;
import io.github.sudoitir.rahdar.platform.scrape.QueueSnapshots;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarkChanges;
import io.github.sudoitir.rahdar.platform.scrape.QuietMarks;
import io.github.sudoitir.rahdar.platform.scrape.ScrapeCadence;
import io.github.sudoitir.rahdar.support.ModuleIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisNodes;
import io.github.sudoitir.rahdar.system.artemis.MessageOperations;
import io.github.sudoitir.rahdar.system.artemis.QueueLifecycleOperations;
import org.springframework.modulith.test.ApplicationModuleTest;
import org.springframework.modulith.test.ApplicationModuleTest.BootstrapMode;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Bulk starts with its direct dependencies only (task 5.14, ADR-0093). It pulls in three feature
 * modules at once, each of which needs platform beans bulk itself never touches; those are mocked
 * here rather than declared as bulk's own dependencies (the same pattern {@code RoutingModuleTest}
 * and {@code TriageModuleTest} use for their own dependencies' needs).
 */
@ApplicationModuleTest(mode = BootstrapMode.DIRECT_DEPENDENCIES, extraIncludes = "system.artemis")
class BulkModuleTest extends ModuleIntegrationTest {

    /** Queue configuration, in a direct dependency, finds the cluster's system extension through the broker module. */
    /** Cluster registration, pulled in through a dependency, checks every broker address against the endpoint policy. */
    @MockitoBean
    EndpointPolicy endpointPolicy;

    @MockitoBean
    SystemExtensions systemExtensions;

    /** Queue lifecycle, a direct dependency, locates queues through the scrape module. */
    @MockitoBean
    QueueLocator queueLocator;

    /** The dead-letter view, in a direct dependency, answers from the scrape's discovery cache. */
    @MockitoBean
    DeadLetterCache deadLetterCache;

    /** The lists of subscriptions, in a direct dependency, show what an operator said of a queue without consumers. */
    @MockitoBean
    QuietMarks quietMarks;

    /** And making such a mark tells the other replicas through the scrape module. */
    @MockitoBean
    QuietMarkChanges quietMarkChanges;

    /** The dead-letter mappings, in a direct dependency, check a topic's name against the discovered destination names. */
    @MockitoBean
    DestinationNames destinationNames;

    /** And drops a destroyed queue's snapshot rows through it. */
    @MockitoBean
    QueueSnapshotUpsert queueSnapshots;

    /** The queue snapshot cache reads a cluster's live nodes through the clusters module. */
    @MockitoBean
    ClusterDirectory clusterDirectory;

    /** The scrape cycle, in a direct dependency, persists each node's split-brain verdict through the clusters module. */
    @MockitoBean
    NodeStateRecorder nodeStateRecorder;

    /** The single-queue commands connect to a node through the broker module. */
    @MockitoBean
    BrokerConnections brokerConnections;

    /** The Artemis module's connection options read a cluster's stored accounts through the clusters module. */
    @MockitoBean
    ConnectionSettingsSource connectionSettings;

    /** Queue lifecycle runs its per-node fan-out through the clusters module. */
    @MockitoBean
    BrokerCommands brokerCommands;

    /** The resources module's connection control, and the Artemis module, reach a cluster through the gateway. */
    @MockitoBean
    BrokerGateway gateway;

    /** Messages reads and acts on a queue's messages through the broker module. */
    @MockitoBean
    BrokerMessages brokerMessages;

    @MockitoBean
    WholeClusterOperations wholeClusterOperations;

    /** The clusters module's service reads each cluster's system through the broker module. */
    @MockitoBean
    BrokerSystems brokerSystems;

    /** The clusters module's service opens sessions to the brokers through the broker module. */
    @MockitoBean
    BrokerSessions brokerSessions;

    /** And limits its calls to a node through it. */
    @MockitoBean
    NodeCallLimiter nodeCallLimiter;

    /** The clusters module's service checks the data plane through the broker module. */
    @MockitoBean
    DataPlaneCheck dataPlaneCheck;

    /** Queue lifecycle runs its broker calls through the Artemis module. */
    @MockitoBean
    QueueLifecycleOperations queueLifecycleOperations;

    /** Messages expires through the Artemis module's message operations. */
    @MockitoBean
    MessageOperations messageOperations;

    /** Bulk's run tracks its own Core consumers for the DLQ view through this manager directly. */
    @MockitoBean
    BrokerNotifications coreSubscriptionManager;

    /**
     * The kernel's permission checks walk the scope hierarchy. Mocked as the clusters module's
     * implementation rather than as {@code ScopeHierarchy}: bulk boots that module, so mocking the
     * interface would replace the real {@code clusterEnvironmentIndex} bean that {@code ClusterService}
     * injects by type.
     */
    @MockitoBean
    ClusterEnvironmentIndex clusterEnvironmentIndex;

    /** Preview reads the aggregated queue list, cached in the scrape module. */
    @MockitoBean
    QueueSnapshots queueSnapshotReads;

    /** The aggregator's freshness window is a scrape-module setting. */
    @MockitoBean
    ScrapeCadence scrapeCadence;

    /** The resources module's MCP tools read the MCP module's own settings. */
    @MockitoBean
    McpProperties mcpProperties;

    /** ...and resolve a tool argument's resource through it. */
    @MockitoBean
    McpResources mcpResources;

    /** Message bodies reach a response only through the content policy. */
    @MockitoBean
    ContentPolicy contentPolicy;

    /** A masked field revealed by a governance override is itself audited. */
    @MockitoBean
    ClearViewAudit clearViewAudit;

    @MockitoBean
    ArtemisNodes artemisNodes;

    /** The estate's subscriptions, in a direct dependency, name each one's kind through the clusters module. */
    @MockitoBean
    ClusterKinds clusterKinds;

    /** The resource controllers, in a direct dependency, resolve a target's nodes through the clusters module. */
    @MockitoBean
    ResourceTargets resourceTargets;
}
