package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds.SubjectName;
import java.util.List;
import org.junit.jupiter.api.Test;

/** What people call the subscription behind the text its samples are kept under. */
class SubjectNameTest {

    private static KindInfo kind(String id, ResourceClass resourceClass, String parent) {
        return new KindInfo(
                KindId.of(id), new KindName(id, id), resourceClass, parent == null ? null : KindId.of(parent));
    }

    @Test
    void aGroupIsNamedByTheGroupAndNotByItsTopic() {
        List<KindInfo> kinds = List.of(
                kind("log.topic", ResourceClass.DESTINATION, null),
                kind("log.partition", ResourceClass.PARTITION, "log.topic"),
                kind("log.group-topic", ResourceClass.SUBSCRIPTION, "log.group"));

        assertThat(ResourceIds.subjectName(kinds, "audit%2Ftrail/orders"))
                .contains(new SubjectName("audit/trail", "orders"));
    }

    @Test
    void aQueueInANamespaceIsNamedByTheQueue() {
        List<KindInfo> kinds = List.of(
                kind("mq.vhost", ResourceClass.NAMESPACE, null),
                kind("mq.queue", ResourceClass.SUBSCRIPTION, "mq.vhost"));

        assertThat(ResourceIds.subjectName(kinds, "%2F/orders.us")).contains(new SubjectName("orders.us", "/"));
    }

    @Test
    void elsewhereASlashDoesNotTellAQueueFromADurableSubscription() {
        List<KindInfo> kinds = List.of(
                kind("jms.queue", ResourceClass.SUBSCRIPTION, null),
                kind("jms.durable", ResourceClass.SUBSCRIPTION, "jms.topic"),
                kind("jms.topic", ResourceClass.DESTINATION, null));

        assertThat(ResourceIds.subjectName(kinds, "orders")).contains(new SubjectName("orders", null));
        assertThat(ResourceIds.subjectName(kinds, "orders/app/audit")).isEmpty();
        assertThat(ResourceIds.subjectName(List.of(), "orders/eu")).isEmpty();
        assertThat(ResourceIds.subjectName(kinds, ResourceId.parse("jms.durable/orders/app/audit")))
                .contains(new SubjectName("orders", "audit"));
        assertThat(ResourceIds.subjectName(kinds, ResourceId.parse("jms.queue/orders%2Fapp%2Faudit")))
                .contains(new SubjectName("orders/app/audit", null));
    }

    @Test
    void aPathOfAKindThatIsNotKnownHasNoName() {
        assertThat(ResourceIds.subjectName(List.of(), ResourceId.parse("mq.queue/team-a/payroll")))
                .isEmpty();
    }
}
