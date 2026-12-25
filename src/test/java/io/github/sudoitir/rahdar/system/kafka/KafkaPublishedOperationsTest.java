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

import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClustersProblems;
import io.github.sudoitir.rahdar.system.kafka.KafkaAclChanges.AclChangeParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedOperations.AclChangeInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedOperations.GroupDeleteInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedOperations.TopicDeleteInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.DeleteParams;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicLifecycle.PreviewView;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclPreview;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

/** A Kafka operation run by its type pins what its own preview saw, and asks that preview for the permission. */
class KafkaPublishedOperationsTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private final KafkaTopicLifecycle topics = mock(KafkaTopicLifecycle.class);
    private final ClusterFeatureGuard guard = mock(ClusterFeatureGuard.class);
    private final KafkaPublishedOperations published = new KafkaPublishedOperations();

    @Test
    void aTopicDeletePinsTheGroupsAndRecordsItsPreviewCounted() {
        when(topics.previewDelete(CLUSTER, "orders"))
                .thenReturn(new PreviewView(
                        "orders",
                        "etag-1",
                        "print-1",
                        null,
                        List.of("billing"),
                        9L,
                        "EXACT",
                        3,
                        1,
                        3,
                        100,
                        false,
                        List.of()));

        assertThat(published.publishedTopicDelete(topics, guard).resolve(new TopicDeleteInput(CLUSTER, "orders", null)))
                .isEqualTo(new DeleteParams(CLUSTER, "orders", "etag-1", "print-1", false));
    }

    @Test
    void aTopicTheCallerMayNotDeleteIsRefusedBeforeAnythingIsShown() {
        when(topics.previewDelete(CLUSTER, "orders")).thenThrow(new AccessDeniedException("no"));

        assertThatThrownBy(() -> published
                        .publishedTopicDelete(topics, guard)
                        .resolve(new TopicDeleteInput(CLUSTER, "orders", true)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void whatTheClusterCannotDoIsRefusedBeforeTheBrokerIsAsked() {
        doThrow(new ConflictException(ClustersProblems.FEATURE_UNAVAILABLE, "Too old."))
                .when(guard)
                .require(CLUSTER, ClusterFeatureIds.KAFKA_GROUPS_DELETE);

        assertThatThrownBy(() ->
                        published.publishedGroupDelete(topics, guard).resolve(new GroupDeleteInput(CLUSTER, "billing")))
                .isInstanceOf(ConflictException.class);
        verify(guard).requireSystem(CLUSTER, "kafka");
        verifyNoInteractions(topics);
    }

    private static final Acl READ = new Acl("User:app", "*", "read", "allow", "topic", "literal", "orders");

    private static KafkaAclChanges aclChanges(KafkaAcls acls) {
        return new KafkaAclChanges(
                acls,
                mock(BrokerGateway.class),
                mock(OperationGate.class),
                mock(AuditService.class),
                mock(ActorResolver.class));
    }

    @Test
    void anAclChangePinsTheAclsItsPreviewReadAndTakesEachRuleAsKafkaNamesIt() {
        KafkaAcls acls = mock(KafkaAcls.class);
        when(acls.preview(eq(CLUSTER), any()))
                .thenReturn(new AclPreview(List.of(), List.of(), List.of(), 1, 0, "etag-1"));
        Acl typed = new Acl(" User:app", "*", "READ", "Allow", "Topic", "LITERAL", "orders");

        assertThat(published
                        .publishedAclChange(aclChanges(acls), guard)
                        .resolve(new AclChangeInput(CLUSTER, List.of(typed), null)))
                .isEqualTo(new AclChangeParams(CLUSTER, List.of(READ), List.of(), "etag-1"));
    }

    @Test
    void anAclChangeIsRefusedWithoutThePermissionAndWithNothingToDo() {
        KafkaAcls acls = mock(KafkaAcls.class);
        var operation = published.publishedAclChange(aclChanges(acls), guard);
        when(acls.preview(eq(CLUSTER), any()))
                .thenReturn(new AclPreview(List.of(), List.of(), List.of(), 0, 0, "etag-1"));
        AclChangeInput empty = new AclChangeInput(CLUSTER, null, List.of());

        assertThatThrownBy(() -> operation.resolve(empty))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least one ACL");

        when(acls.preview(eq(CLUSTER), any())).thenThrow(new AccessDeniedException("no"));
        assertThatThrownBy(() -> operation.resolve(empty)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void anAclChangeIsRefusedOnAClusterWithoutAnAuthorizerBeforeTheBrokerIsAsked() {
        doThrow(new ConflictException(ClustersProblems.FEATURE_UNAVAILABLE, "No authorizer."))
                .when(guard)
                .require(CLUSTER, ClusterFeatureIds.KAFKA_ACLS);
        KafkaAcls acls = mock(KafkaAcls.class);
        var operation = published.publishedAclChange(aclChanges(acls), guard);
        AclChangeInput input = new AclChangeInput(CLUSTER, List.of(READ), null);

        assertThatThrownBy(() -> operation.resolve(input)).isInstanceOf(ConflictException.class);
        verify(guard).requireSystem(CLUSTER, "kafka");
        verifyNoInteractions(acls);
    }
}
