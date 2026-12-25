package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import io.github.sudoitir.openbroker.kafka.schema.CompatibilityLevel;
import io.github.sudoitir.openbroker.kafka.schema.SchemaType;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClustersProblems;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.ConnectorChange;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.ConnectorChangeInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.ConnectorControl;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.ConnectorControlInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.PartitionRef;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.PartitionsInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.SchemaChange;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedAdministration.SchemaInput;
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
}
