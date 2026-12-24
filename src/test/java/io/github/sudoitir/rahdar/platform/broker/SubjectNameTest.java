package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.KindId;
import io.github.sudoitir.openbroker.model.ResourceClass;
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
                .isEqualTo(new SubjectName("audit/trail", "orders"));
    }

    @Test
    void aQueueInANamespaceIsNamedByTheQueue() {
        List<KindInfo> kinds = List.of(
                kind("mq.vhost", ResourceClass.NAMESPACE, null),
                kind("mq.queue", ResourceClass.SUBSCRIPTION, "mq.vhost"));

        assertThat(ResourceIds.subjectName(kinds, "%2F/orders.us")).isEqualTo(new SubjectName("orders.us", "/"));
    }

    @Test
    void elsewhereASlashIsAPartOfTheName() {
        List<KindInfo> kinds = List.of(kind("jms.queue", ResourceClass.SUBSCRIPTION, null));

        assertThat(ResourceIds.subjectName(kinds, "orders/100%25")).isEqualTo(new SubjectName("orders/100%25", null));
        assertThat(ResourceIds.subjectName(List.of(), "orders/eu")).isEqualTo(new SubjectName("orders/eu", null));
    }
}
