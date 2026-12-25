package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.kafka.schema.CompatibilityLevel;
import io.github.sudoitir.openbroker.kafka.schema.SchemaType;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClustersProblems;
import io.github.sudoitir.rahdar.system.kafka.KafkaBrokerConfigChanges.BrokerConfigParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaHangingAborts.HangingAbortParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.BindingInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.BrokerConfigInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.ConnectorChange;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.ConnectorChangeInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.ConnectorControl;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.ConnectorControlInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.HangingTransactionInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.PartitionRef;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.PartitionsInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.ReassignInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.SchemaChange;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.SchemaInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.TransactionInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaSchemaBindings.BindingParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaSchemaReviews.SchemaPreview;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaReplicationViews.ReplicaMoveRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigPreview;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.HangingAbortPreview;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** An input says exactly what it changes: what an action would ignore, or needs and lacks, is refused. */
class KafkaPublishedAdministrationTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String VALUE = "canary-not-to-be-seen";

    private final ClusterFeatureGuard guard = mock(ClusterFeatureGuard.class);
    private final KafkaSchemaReviews schemas = mock(KafkaSchemaReviews.class);
    private final KafkaConnectorChanges connectors = mock(KafkaConnectorChanges.class);
    private final KafkaPublishedAdministration published = new KafkaPublishedAdministration();

    private void schema(
            SchemaChange action, String subject, String type, String text, String level, Boolean permanent) {
        published
                .publishedSchemaWrite(schemas, guard)
                .resolve(new SchemaInput(CLUSTER, action, subject, type, text, level, permanent));
    }

    @Test
    void aCompatibilityWithoutASubjectIsTheDefaultButAnEmptyNameIsAMistake() {
        schema(SchemaChange.SET_COMPATIBILITY, null, null, null, "FULL", null);
        verify(schemas).planCompatibility(CLUSTER, null, CompatibilityLevel.FULL);

        assertThatThrownBy(() -> schema(SchemaChange.SET_COMPATIBILITY, " ", null, null, "FULL", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("subject");
    }

    @Test
    void aSchemaChangeTakesOnlyTheFieldsOfItsAction() {
        schema(SchemaChange.REGISTER, "orders-value", "AVRO", "{}", null, null);
        verify(schemas).planRegister(CLUSTER, "orders-value", SchemaType.AVRO, "{}");
        schema(SchemaChange.DELETE, "orders-value", null, null, null, null);
        verify(schemas).planDelete(CLUSTER, "orders-value", false);

        assertThatThrownBy(() -> schema(SchemaChange.REGISTER, "orders-value", "AVRO", null, null, null))
                .hasMessageContaining("schema");
        assertThatThrownBy(() -> schema(SchemaChange.DELETE, null, null, null, null, true))
                .hasMessageContaining("subject");
        assertThatThrownBy(() -> schema(SchemaChange.REGISTER, "orders-value", "AVRO", "{}", null, true))
                .hasMessageContaining("permanent");
        assertThatThrownBy(() -> schema(SchemaChange.DELETE, "orders-value", null, null, "NONE", null))
                .hasMessageContaining("level");
    }

    @Test
    void aConnectorChangeNeverPrintsAValueAndRefusesWhatItsActionIgnores() {
        var change = published.publishedConnectorChange(connectors, guard);
        ConnectorChangeInput delete =
                new ConnectorChangeInput(CLUSTER, ConnectorChange.DELETE, "sink", Map.of("password", VALUE), null);

        assertThat(delete.toString()).contains("password").doesNotContain(VALUE);
        assertThatThrownBy(() -> change.resolve(delete))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("set")
                .hasMessageNotContaining(VALUE);
        verifyNoInteractions(connectors);

        change.resolve(new ConnectorChangeInput(CLUSTER, ConnectorChange.DELETE, "sink", null, null));
        verify(connectors).planDelete(CLUSTER, "sink");
    }

    @Test
    void aPauseWithTheOptionsOfARestartIsRefused() {
        var control = published.publishedConnectorControl(connectors, guard);
        ConnectorControlInput pause = new ConnectorControlInput(CLUSTER, ConnectorControl.PAUSE, "sink", true, null);

        assertThatThrownBy(() -> control.resolve(pause)).hasMessageContaining("includeTasks");
        verifyNoInteractions(connectors);
    }

    @Test
    void whatTheClusterCannotDoIsRefusedBeforeTheBrokerIsAsked() {
        KafkaReplication replication = mock(KafkaReplication.class);
        doThrow(new ConflictException(ClustersProblems.FEATURE_UNAVAILABLE, "Too old."))
                .when(guard)
                .require(eq(CLUSTER), any());
        PartitionsInput input = new PartitionsInput(CLUSTER, List.of(new PartitionRef("orders", 0)));

        assertThatThrownBy(() -> published
                        .publishedReassignmentCancel(replication, guard)
                        .resolve(input))
                .isInstanceOf(ConflictException.class);
        verify(guard).requireSystem(CLUSTER, "kafka");
        verify(guard).require(CLUSTER, ClusterFeatureIds.KAFKA_REASSIGNMENT);
        verifyNoInteractions(replication);
    }

    /** Each preview's etag goes into the parameters, so what runs is held to the state that was read. */
    @Test
    void whatIsPinnedIsTheStateThePreviewRead() {
        KafkaBrokerConfigs configs = mock(KafkaBrokerConfigs.class);
        when(configs.preview(CLUSTER, "1", new ConfigChangeRequest(Map.of("log.retention.ms", "1"), null, null)))
                .thenReturn(new ConfigPreview(List.of(), true, "config-etag"));
        assertThat(published
                        .publishedBrokerConfig(configs, guard)
                        .resolve(new BrokerConfigInput(CLUSTER, "1", Map.of("log.retention.ms", "1"), null)))
                .isEqualTo(new BrokerConfigParams(CLUSTER, "1", Map.of("log.retention.ms", "1"), null, "config-etag"));

        KafkaSchemaBindings bindings = mock(KafkaSchemaBindings.class);
        SchemaPreview preview = mock(SchemaPreview.class);
        when(preview.etag()).thenReturn("binding-etag");
        when(bindings.preview(CLUSTER, "orders", "value", "avro")).thenReturn(preview);
        assertThat(published
                        .publishedSchemaBinding(bindings, guard)
                        .resolve(new BindingInput(CLUSTER, "orders", "value", "avro")))
                .isEqualTo(new BindingParams(CLUSTER, "orders", "value", "avro", "binding-etag"));

        KafkaHangingTransactions hanging = mock(KafkaHangingTransactions.class);
        HangingAbortPreview held = mock(HangingAbortPreview.class);
        when(held.etag()).thenReturn("hanging-etag");
        when(hanging.abortPreview(CLUSTER, "orders", 3, 42L)).thenReturn(held);
        KafkaHangingAborts aborts = new KafkaHangingAborts(
                hanging,
                mock(BrokerGateway.class),
                mock(OperationGate.class),
                mock(AuditService.class),
                mock(ActorResolver.class));
        assertThat(published
                        .publishedHangingAbort(aborts, guard)
                        .resolve(new HangingTransactionInput(CLUSTER, "orders", 3, 42L)))
                .isEqualTo(new HangingAbortParams(CLUSTER, "orders", 3, 42L, "hanging-etag"));
    }

    @Test
    void theOtherTypesHandTheirInputToTheServiceThatPlansIt() {
        KafkaReplication replication = mock(KafkaReplication.class);
        published
                .publishedReassignment(replication, guard)
                .resolve(new ReassignInput(CLUSTER, "orders", 2, List.of(3, 1), 1_000_000L));
        verify(replication).planReassign(CLUSTER, "orders", 2, new ReplicaMoveRequest(List.of(3, 1), 1_000_000L, null));

        PartitionsInput partitions = new PartitionsInput(CLUSTER, List.of(new PartitionRef("orders", 0)));
        published.publishedElection(replication, guard).resolve(partitions);
        verify(replication).planElection(CLUSTER, partitions.selection());

        KafkaTransactionAborts aborts = mock(KafkaTransactionAborts.class);
        published.publishedTransactionAbort(aborts, guard).resolve(new TransactionInput(CLUSTER, "tx"));
        verify(aborts).plan(CLUSTER, "tx");

        var control = published.publishedConnectorControl(connectors, guard);
        control.resolve(new ConnectorControlInput(CLUSTER, ConnectorControl.RESTART, "sink", true, true));
        verify(connectors).planControl(CLUSTER, "sink", "RESTART", true, true);
        control.resolve(new ConnectorControlInput(CLUSTER, ConnectorControl.PAUSE, "sink", null, null));
        verify(connectors).planControl(CLUSTER, "sink", "PAUSE", null, null);
    }

    @Test
    void aConnectorIsCreatedFromItsSettingsAndUpdatedByWhatChanges() {
        var change = published.publishedConnectorChange(connectors, guard);
        Map<String, String> settings = Map.of("tasks.max", "2");

        change.resolve(new ConnectorChangeInput(CLUSTER, ConnectorChange.CREATE, "sink", settings, null));
        verify(connectors).planCreate(CLUSTER, "sink", settings);
        change.resolve(new ConnectorChangeInput(CLUSTER, ConnectorChange.UPDATE, "sink", settings, List.of("topics")));
        verify(connectors).planUpdate(CLUSTER, "sink", settings, List.of("topics"));

        ConnectorChangeInput removing =
                new ConnectorChangeInput(CLUSTER, ConnectorChange.CREATE, "sink", settings, List.of("topics"));
        assertThatThrownBy(() -> change.resolve(removing)).hasMessageContaining("remove");
    }
}
