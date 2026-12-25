package io.github.sudoitir.rahdar.system.kafka;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import io.github.sudoitir.rahdar.system.kafka.KafkaAclChanges.AclChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaBrokerConfigChanges.BrokerConfigParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaConnectorChanges.ConnectorControlParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaOffsetResets.OffsetResetParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotaChanges.QuotaChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaReplication.CancelParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaReplication.ElectParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaReplication.NamedPartition;
import io.github.sudoitir.rahdar.system.kafka.KafkaReplication.ReassignParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaSchemaBindings.BindingParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaSchemaReviews.SchemaWriteParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicConfigChanges.ConfigChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.CreateParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.DeleteParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.GroupDeleteParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.PartitionsParams;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.EntityPart;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What an approver reads for a topic or group command before releasing it. */
class KafkaGatedOperationsTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final ClusterEnvironmentIndex clusters = mock(ClusterEnvironmentIndex.class);
    private final KafkaTopicLifecycle lifecycle = mock(KafkaTopicLifecycle.class);
    private final KafkaGatedOperations beans = new KafkaGatedOperations();

    KafkaGatedOperationsTest() {
        when(clusters.labelOf(CLUSTER)).thenReturn("prod-eu");
    }

    @Test
    void anApproverReadsTheTopicTheCountsAndWhetherTheCapWasOverridden() {
        GatedOperation<CreateParams> create = beans.topicCreate(lifecycle, clusters);
        CreateParams created = new CreateParams(CLUSTER, "orders", 6, 3, Map.of(), "etag");
        assertThat(create.summary(created)).isEqualTo("Create topic orders on prod-eu");
        assertThat(create.display(created))
                .extracting(DisplayRow::label, DisplayRow::to)
                .contains(tuple("Topic", "orders"), tuple("Partitions", "6"));

        GatedOperation<DeleteParams> delete = beans.topicDelete(lifecycle, clusters);
        DeleteParams overridden = new DeleteParams(CLUSTER, "orders", "etag", "fp", true);
        DeleteParams withinCap = new DeleteParams(CLUSTER, "orders", "etag", "fp", false);
        assertThat(delete.summary(withinCap)).isEqualTo("Delete topic orders on prod-eu");
        assertThat(delete.display(overridden)).extracting(DisplayRow::to).contains("yes");
        assertThat(delete.display(withinCap)).extracting(DisplayRow::to).contains("no");

        GatedOperation<PartitionsParams> partitions = beans.increasePartitions(lifecycle, clusters);
        PartitionsParams raised = new PartitionsParams(CLUSTER, "orders", 12, "etag");
        assertThat(partitions.summary(raised)).isEqualTo("Raise partitions of orders to 12 on prod-eu");
        assertThat(partitions.display(raised)).extracting(DisplayRow::label).contains("Topic", "Partitions");

        GatedOperation<GroupDeleteParams> group = beans.deleteGroup(lifecycle, clusters);
        GroupDeleteParams params = new GroupDeleteParams(CLUSTER, "billing", "etag");
        assertThat(group.summary(params)).isEqualTo("Delete group billing on prod-eu");
        assertThat(group.display(params)).extracting(DisplayRow::label).containsExactly("Cluster", "Group");
    }

    @Test
    void anApproverReadsWhichAclsAreAddedAndRemovedBeforeReleasingThem() {
        KafkaAclChanges aclChanges = mock(KafkaAclChanges.class);
        Acl added = new Acl("User:app", "*", "read", "allow", "topic", "literal", "orders");
        Acl removed = new Acl("User:old", "*", "write", "deny", "group", "literal", "billing");
        AclChangeParams change = new AclChangeParams(CLUSTER, List.of(added), List.of(removed), "etag");
        AclChangeParams addOnly = new AclChangeParams(CLUSTER, List.of(added), List.of(), "etag");

        GatedOperation<AclChangeParams> acls = beans.aclChange(aclChanges, clusters);
        acls.replay(change);

        assertThat(acls.summary(change)).isEqualTo("Add 1 and remove 1 ACLs on prod-eu");
        assertThat(acls.display(change))
                .extracting(DisplayRow::label, DisplayRow::to)
                .contains(
                        tuple("Cluster", "prod-eu"),
                        tuple("Add", "[allow User:app read on topic orders]"),
                        tuple("Remove", "[deny User:old write on group billing]"));
        assertThat(acls.display(addOnly)).extracting(DisplayRow::to).contains("none");
        assertThat(acls.scope(change).clusterId()).isEqualTo(CLUSTER);
        assertThat(acls.traits(change)).containsExactlyInAnyOrder(Trait.DESTRUCTIVE, Trait.ACCESS_CONTROL);
        assertThat(acls.traits(addOnly)).containsExactlyInAnyOrder(Trait.DESTRUCTIVE, Trait.ACCESS_CONTROL);
        verify(aclChanges).replay(change);
    }

    @Test
    void aBrokerSettingIsHeldByAPolicyForSettingsAndByOneForDestructiveChanges() {
        GatedOperation<BrokerConfigParams> change =
                beans.brokerConfigChange(mock(KafkaBrokerConfigChanges.class), clusters);

        assertThat(change.traits(new BrokerConfigParams(CLUSTER, "1", Map.of("log.retention.ms", "1"), null, "etag")))
                .containsExactlyInAnyOrder(Trait.DESTRUCTIVE, Trait.SETTINGS);
    }

    @Test
    void anApproverReadsThatAnAclCoversAPrefixOrOneHostOnly() {
        Acl wide = new Acl("User:app", "10.0.0.7", "read", "allow", "topic", "prefixed", "orders-");

        assertThat(beans.aclChange(mock(KafkaAclChanges.class), clusters)
                        .display(new AclChangeParams(CLUSTER, List.of(wide), List.of(), "etag")))
                .extracting(DisplayRow::to)
                .contains("[allow User:app read on topic names starting with orders- from host 10.0.0.7]");
    }

    @Test
    void anApproverReadsAQuotaChangeAndOnlyALowerOrDefaultOneIsDestructive() {
        KafkaQuotaChanges quotaChanges = mock(KafkaQuotaChanges.class);
        List<EntityPart> app = List.of(new EntityPart("user", "app"), new EntityPart("client-id", "loader"));
        QuotaChangeParams lowers = new QuotaChangeParams(
                CLUSTER,
                app,
                Map.of("producer_byte_rate", 524_288.0),
                List.of(),
                Map.of("producer_byte_rate", 1_048_576.0),
                "e",
                true);
        QuotaChangeParams raises = new QuotaChangeParams(
                CLUSTER,
                app,
                Map.of("producer_byte_rate", 2_097_152.0),
                List.of("consumer_byte_rate"),
                Map.of(),
                "e",
                false);

        GatedOperation<QuotaChangeParams> quota = beans.quotaChange(quotaChanges, clusters);
        quota.replay(lowers);

        assertThat(quota.summary(lowers)).isEqualTo("Change client quota of user app, client-id loader on prod-eu");
        assertThat(quota.display(lowers))
                .extracting(DisplayRow::label, DisplayRow::from, DisplayRow::to)
                .contains(tuple("producer byte rate", "1 MiB/s", "512 KiB/s"));
        assertThat(quota.display(raises))
                .extracting(DisplayRow::label, DisplayRow::to)
                .contains(tuple("producer byte rate", "2 MiB/s"), tuple("consumer byte rate", null));
        assertThat(quota.traits(lowers)).containsExactly(Trait.DESTRUCTIVE);
        assertThat(quota.traits(raises)).isEmpty();
        assertThat(quota.scope(lowers).clusterId()).isEqualTo(CLUSTER);
        verify(quotaChanges).replay(lowers);
    }

    @Test
    void anApproverReadsAConnectorChangeWithoutItsSecretsAndOnlyACreateIsNotDestructive() {
        KafkaConnectorChanges connectorChanges = mock(KafkaConnectorChanges.class);
        ConnectorChangeParams update = new ConnectorChangeParams(
                CLUSTER,
                "update",
                "s3-sink",
                Map.of("tasks.max", "4"),
                Map.of("password", "hunter2"),
                List.of("flush.size"),
                Map.of("tasks.max", "1", "flush.size", "100"),
                "e");
        ConnectorChangeParams create = new ConnectorChangeParams(
                CLUSTER, "create", "s3-sink", Map.of("topics", "orders"), Map.of(), List.of(), Map.of(), "e");

        GatedOperation<ConnectorChangeParams> connector = beans.connectorChange(connectorChanges, clusters);
        connector.replay(update);

        assertThat(connector.summary(update)).isEqualTo("Update connector s3-sink on prod-eu");
        assertThat(connector.display(update))
                .extracting(DisplayRow::label, DisplayRow::from, DisplayRow::to)
                .contains(
                        tuple("tasks.max", "1", "4"),
                        tuple("flush.size", "100", null),
                        tuple("password", null, "a secret, not shown"));
        assertThat(connector.display(update).toString()).doesNotContain("hunter2");
        assertThat(connector.redactedPaths()).containsExactlyInAnyOrder("/set", "/secretSet", "/before", "/etag");
        assertThat(connector.traits(update)).containsExactly(Trait.DESTRUCTIVE);
        assertThat(connector.traits(create)).isEmpty();
        verify(connectorChanges).replay(update);
    }

    @Test
    void aConnectorSettingIsShownWithoutTheAccountOrPasswordInIt() {
        KafkaConnectorChanges connectorChanges = mock(KafkaConnectorChanges.class);
        ConnectorChangeParams update = new ConnectorChangeParams(
                CLUSTER,
                "update",
                "db",
                Map.of(
                        "connection.url", "jdbc:postgresql://db/a?user=ops&password=after-example",
                        "connection.uri", "mongodb://ops:after-example@m:27017",
                        "database.password", "after-example",
                        "topics", "orders"),
                Map.of(),
                List.of("old.uri"),
                Map.of(
                        "connection.url", "jdbc:postgresql://db/a?user=ops&password=before-example",
                        "connection.uri", "mongodb://ops:before-example@m:27017",
                        "database.password", "before-example",
                        "old.uri", "amqp://ops:before-example@r:5672",
                        "topics", "orders"),
                "e");

        List<DisplayRow> rows =
                beans.connectorChange(connectorChanges, clusters).display(update);

        assertThat(rows.toString()).doesNotContain("before-example").doesNotContain("after-example");
        assertThat(rows)
                .extracting(DisplayRow::label, DisplayRow::from, DisplayRow::to)
                .contains(
                        tuple(
                                "connection.url",
                                "jdbc:postgresql://db/a?user=ops&password=[redacted]",
                                ChangedRows.NOT_SHOWN),
                        tuple("connection.uri", "mongodb://[redacted]@m:27017", ChangedRows.NOT_SHOWN),
                        tuple("database.password", "[redacted]", ChangedRows.NOT_SHOWN),
                        tuple("old.uri", "amqp://[redacted]@r:5672", null));
        assertThat(rows).extracting(DisplayRow::label).doesNotContain("topics");
    }

    @Test
    void aConnectorSecretThatGoesReadsAsRemovedAndOneThatIsReplacedAsNew() {
        ConnectorChangeParams update = new ConnectorChangeParams(
                CLUSTER,
                "update",
                "db",
                Map.of(),
                Map.of("sasl.password", "example"),
                List.of("database.password"),
                Map.of("sasl.password", "a secret, not shown", "database.password", "a secret, not shown"),
                "e");

        assertThat(beans.connectorChange(mock(KafkaConnectorChanges.class), clusters)
                        .display(update))
                .extracting(DisplayRow::label, DisplayRow::from, DisplayRow::to)
                .contains(
                        tuple("database.password", "a secret, not shown", null),
                        tuple("sasl.password", "a secret, not shown", ChangedRows.NOT_SHOWN));
    }

    @Test
    void anApproverReadsAConnectorControlAndOnlyARestartIsDestructive() {
        KafkaConnectorChanges connectorChanges = mock(KafkaConnectorChanges.class);
        ConnectorControlParams restart = new ConnectorControlParams(CLUSTER, "s3-sink", "restart", true, true, "e");
        ConnectorControlParams pause = new ConnectorControlParams(CLUSTER, "s3-sink", "pause", false, false, "e");

        GatedOperation<ConnectorControlParams> control = beans.connectorControl(connectorChanges, clusters);
        control.replay(restart);

        assertThat(control.summary(pause)).isEqualTo("Pause connector s3-sink on prod-eu");
        assertThat(control.display(restart)).extracting(DisplayRow::to).contains("failed only");
        assertThat(control.traits(restart)).containsExactly(Trait.DESTRUCTIVE);
        assertThat(control.traits(pause)).isEmpty();
        verify(connectorChanges).replay(restart);
    }

    @Test
    void anApproverReadsATopicSettingWithItsValueNowAndAfter() {
        KafkaTopicConfigChanges configChanges = mock(KafkaTopicConfigChanges.class);
        ConfigChangeParams change =
                new ConfigChangeParams(CLUSTER, "orders", Map.of("retention.ms", "60000"), List.of("segment.ms"), "e");
        when(configChanges.rows(change))
                .thenReturn(List.of(new DisplayRow("retention.ms", "604800000 (7 days)", "60000 (1 minute)")));

        GatedOperation<ConfigChangeParams> config = beans.topicConfigChange(configChanges, clusters);
        config.replay(change);

        assertThat(config.summary(change)).isEqualTo("Change settings of topic orders on prod-eu");
        assertThat(config.display(change))
                .containsExactly(
                        DisplayRow.of("Cluster", "prod-eu"),
                        DisplayRow.of("Topic", "orders"),
                        new DisplayRow("retention.ms", "604800000 (7 days)", "60000 (1 minute)"));
        verify(configChanges).replay(change);
    }

    @Test
    void anApproverReadsAPreferredElectionAReplicaMoveAndACancel() {
        KafkaReplication replication = mock(KafkaReplication.class);
        when(clusters.environmentOf(CLUSTER)).thenReturn(UUID.randomUUID());
        ElectParams elect = new ElectParams(CLUSTER, List.of(new NamedPartition("orders", 0)), "etag");
        ReassignParams move = new ReassignParams(CLUSTER, "orders", 0, List.of(1, 2), 1_000L, "etag");
        CancelParams cancel = new CancelParams(CLUSTER, List.of(new NamedPartition("orders", 0)), "etag");

        KafkaReplicationGatedOperations replicationBeans = new KafkaReplicationGatedOperations();
        GatedOperation<ElectParams> election = replicationBeans.electPreferred(replication, clusters);
        assertThat(election.summary(elect)).contains("1 partitions").contains("prod-eu");
        assertThat(election.display(elect)).extracting(DisplayRow::label).contains("Cluster", "Partitions");
        assertThat(election.scope(elect).clusterId()).isEqualTo(CLUSTER);
        assertThat(election.traits(elect)).isNotEmpty();

        GatedOperation<ReassignParams> reassign = replicationBeans.reassignReplicas(replication, clusters);
        assertThat(reassign.summary(move)).contains("orders-0").contains("prod-eu");
        assertThat(reassign.display(move)).extracting(DisplayRow::to).contains("[1, 2]", "1000");

        GatedOperation<CancelParams> stop = replicationBeans.cancelReassignment(replication, clusters);
        assertThat(stop.summary(cancel)).contains("1 replica").contains("prod-eu");
        assertThat(stop.display(cancel)).extracting(DisplayRow::label).contains("Partitions");
        stop.replay(cancel);
        verify(replication).replayCancel(cancel);
    }

    @Test
    void anApproverSeesWhetherASchemaDeleteIsPermanent() {
        List<DisplayRow> permanent = KafkaSchemaGatedOperations.schemaRows(
                clusters, new SchemaWriteParams(CLUSTER, "delete", "orders-value", null, null, null, true, "e"));
        List<DisplayRow> soft = KafkaSchemaGatedOperations.schemaRows(
                clusters, new SchemaWriteParams(CLUSTER, "delete", "orders-value", null, null, null, false, "e"));
        List<DisplayRow> level = KafkaSchemaGatedOperations.schemaRows(
                clusters,
                new SchemaWriteParams(CLUSTER, "compatibility", "orders-value", null, null, "BACKWARD", null, "e"));

        assertThat(permanent)
                .extracting(DisplayRow::label, DisplayRow::to)
                .contains(tuple("Permanent", "yes — the schemas cannot be restored"));
        assertThat(soft).extracting(DisplayRow::to).anyMatch(value -> value != null && value.startsWith("no"));
        assertThat(level).extracting(DisplayRow::label, DisplayRow::to).contains(tuple("Compatibility", "BACKWARD"));
    }

    @Test
    void anApproverReadsASchemaChangeAndABindingBeforeReleasingIt() {
        KafkaSchemaReviews reviews = mock(KafkaSchemaReviews.class);
        KafkaSchemaBindings bindings = mock(KafkaSchemaBindings.class);
        String schema = "x".repeat(200);
        SchemaWriteParams params = new SchemaWriteParams(CLUSTER, "register", null, "AVRO", schema, null, null, "e");
        SchemaWriteParams shortSchema =
                new SchemaWriteParams(CLUSTER, "register", "orders-value", "AVRO", "{}", null, null, "e");
        BindingParams bind = new BindingParams(CLUSTER, "orders", "value", "avro", "e");

        KafkaSchemaGatedOperations schemaBeans = new KafkaSchemaGatedOperations();
        GatedOperation<SchemaWriteParams> write = schemaBeans.schemaWrite(reviews, clusters);
        GatedOperation<BindingParams> binding = schemaBeans.schemaBinding(bindings, clusters);
        write.replay(params);
        binding.replay(bind);

        assertThat(write.summary(params)).isEqualTo("Change schema register on prod-eu");
        assertThat(write.display(params))
                .extracting(DisplayRow::label, DisplayRow::to)
                .contains(tuple("Subject", "default"), tuple("Schema", "x".repeat(117) + "..."));
        assertThat(write.display(shortSchema)).extracting(DisplayRow::to).contains("{}");
        assertThat(binding.summary(bind)).isEqualTo("Bind orders value to avro on prod-eu");
        assertThat(binding.display(bind)).extracting(DisplayRow::label).contains("Topic", "Side", "Serde");
        verify(reviews).replay(params);
        verify(bindings).replay(bind);
    }

    @Test
    void aResetToGivenOffsetsNamesTheOffsetOfEachPartition() {
        GatedOperation<OffsetResetParams> reset = beans.offsetReset(mock(KafkaOffsetResets.class), clusters);
        OffsetResetParams back = new OffsetResetParams(
                CLUSTER,
                "billing",
                null,
                "offsets",
                null,
                "e",
                Map.of("orders", new TreeMap<>(Map.of("0", 6L, "1", 12L))));

        assertThat(reset.summary(back)).isEqualTo("Reset offsets of group billing to given offsets on prod-eu");
        assertThat(reset.display(back))
                .contains(
                        DisplayRow.of("Topics", "orders"),
                        DisplayRow.of("orders, partition 0", "offset 6"),
                        DisplayRow.of("orders, partition 1", "offset 12"));
    }
}
