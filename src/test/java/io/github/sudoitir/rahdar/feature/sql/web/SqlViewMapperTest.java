package io.github.sudoitir.rahdar.feature.sql.web;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.feature.sql.QueryAst.Source;
import io.github.sudoitir.rahdar.feature.sql.QueryResult.Row;
import io.github.sudoitir.rahdar.feature.sql.QueryScopeResolver.ScopedCluster;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.RowView;
import io.github.sudoitir.rahdar.kernel.core.KindName;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts.Of;
import io.github.sudoitir.rahdar.platform.governance.GovernedMessage;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * A row's identity is made once, here, and the rows and the search's {@code done} order both carry it: the browser
 * never rebuilds it from a number a JavaScript double would round.
 */
class SqlViewMapperTest {

    private static final UUID CLUSTER = UUID.fromString("01a2909a-df67-7d50-a3ee-1611b0a100ab");
    private static final UUID NODE = UUID.fromString("01a2909a-df72-7616-ad27-e4cbaba396c7");

    private static final Of IDS = new Of() {
        @Override
        public String subscription(String name) {
            return "activemq.queue/" + name;
        }

        @Override
        public String destination(String name) {
            return name;
        }

        @Override
        public KindName kindLabel(String id) {
            return null;
        }
    };

    private final SqlViewMapper mapper = new SqlViewMapper();

    private static Row row(UUID node, String subscription, long messageId, Map<String, Object> properties) {
        return new Row(
                node,
                node == null ? null : "primary",
                subscription,
                null,
                messageId,
                3,
                true,
                4,
                1_797_753_442_106L,
                0L,
                81L,
                null,
                null,
                null,
                null,
                null,
                "{}",
                false,
                false,
                null,
                properties,
                Source.BROKER,
                null,
                null,
                null,
                null);
    }

    private RowView view(String system, Row row) {
        GovernedMessage governed =
                new GovernedMessage(Map.of(), row.properties(), row.body(), List.of(), List.of(), Map.of(), 1);
        return mapper.toView(IDS, new ScopedCluster(CLUSTER, "c", system), row, governed);
    }

    @Test
    void aClassicIdBeyondWhatAJavaScriptNumberHoldsTravelsExactly() {
        long hash = 1_183_285_592_690_536_949L;

        RowView view = view("activemq", row(NODE, "shop.orders.us", hash, Map.of()));

        assertThat(view.messageId()).isEqualTo("1183285592690536949");
        assertThat(view.key()).endsWith("/1183285592690536949");
    }

    @Test
    void theRowAndTheDoneOrderNameARowByTheSameKey() {
        long hash = 5_278_469_711_064_150_473L;
        Row withNode = row(NODE, "shop.orders.us", hash, Map.of());
        Row withoutNode = row(null, "shop.orders.us", hash, Map.of());

        assertThat(view("activemq", withNode).key()).isEqualTo(mapper.rowKey(IDS, CLUSTER, withNode));
        assertThat(view("activemq", withoutNode).key()).isEqualTo(mapper.rowKey(IDS, CLUSTER, withoutNode));
        assertThat(view("activemq", withoutNode).key()).doesNotContain("01a2909a-df72");
    }

    @Test
    void aKafkaOffsetIsPerPartitionSoThePartitionIsPartOfTheKey() {
        Row zero = row(NODE, "shop.orders.apac", 7L, Map.of("partition", 0));
        Row one = row(NODE, "shop.orders.apac", 7L, Map.of("partition", 1));
        Row nextOffset = row(NODE, "shop.orders.apac", 8L, Map.of("partition", 0));

        assertThat(view("kafka", zero).key()).isNotEqualTo(view("kafka", one).key());
        assertThat(view("kafka", zero).key())
                .isNotEqualTo(view("kafka", nextOffset).key());
        assertThat(view("kafka", one).key()).isEqualTo(mapper.rowKey(IDS, CLUSTER, one));
        assertThat(view("kafka", zero).messageId()).isEqualTo("7");
    }

    @Test
    void aKafkaRecordsKeyShowsInExtAsTheGovernedHeaderSaysIt() {
        Row record = row(NODE, "shop.orders.apac", 7L, Map.of("partition", 0));
        GovernedMessage governed = new GovernedMessage(
                Map.of("key", "order-17"), record.properties(), record.body(), List.of(), List.of(), Map.of(), 1);

        RowView view = mapper.toView(IDS, new ScopedCluster(CLUSTER, "c", "kafka"), record, governed);

        assertThat(view.ext().kafka().key()).isEqualTo("order-17");
        assertThat(view("kafka", record).ext().kafka().key()).isNull();
    }

    @Test
    void aRabbitMqStreamOffsetIsTheKeyWithNoPartition() {
        Row first = row(NODE, "orders-stream", 0L, Map.of());
        Row second = row(NODE, "orders-stream", 1L, Map.of());

        assertThat(view("rabbitmq", first).key())
                .isNotEqualTo(view("rabbitmq", second).key());
        assertThat(view("rabbitmq", second).key()).isEqualTo(mapper.rowKey(IDS, CLUSTER, second));
    }

    @Test
    void aCapturedRowsSourceIdIsExactToo() {
        Row captured = new Row(
                NODE,
                "primary",
                "shop.orders.us",
                null,
                1L,
                3,
                true,
                4,
                1L,
                0L,
                8L,
                null,
                null,
                null,
                null,
                null,
                "{}",
                false,
                false,
                null,
                Map.of(),
                Source.INDEX,
                null,
                null,
                "CAPTURED",
                3_169_626_772_320_172_082L);

        assertThat(view("activemq", captured).sourceMessageId()).isEqualTo("3169626772320172082");
    }
}
