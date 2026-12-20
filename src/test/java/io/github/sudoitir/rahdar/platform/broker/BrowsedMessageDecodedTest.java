package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.openbroker.messaging.MessageHeaders;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.kernel.core.DecodedRecordView;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A record the schema registry decoded is read, searched and shown as its record, not as its wire bytes. */
class BrowsedMessageDecodedTest {

    private static final byte[] WIRE = {0, 0, 0, 0, 7, 2, 4, 6};

    private static BrowsedMessage browsed(DecodedRecordView decoded) {
        Message message = new Message(
                new MessageRef(ResourceId.of("kafka.topic", "orders"), Shard.node(NodeId.of("n")), "7"),
                MessageHeaders.empty(),
                Map.of(),
                MessageBody.of(WIRE),
                Set.of(),
                Map.of());
        return BrowsedMessages.of(message, (_, _) -> decoded);
    }

    @Test
    void aDecodedRecordCarriesItsJsonAsTheBodySoAPredicateOverTheBodyCanMatchIt() {
        DecodedRecordView decoded = new DecodedRecordView(
                "AVRO", 7, "orders-value", Map.of("status", "FAILED"), null, "{\"status\":\"FAILED\"}", Map.of());
        BrowsedMessage wire = browsed(decoded);
        assertThat(wire.bodyEncoding()).isEqualTo(BodyEncoding.BASE64);

        BrowsedMessage read = wire.readAsDecoded();

        assertThat(read.body()).isEqualTo("{\"status\":\"FAILED\"}");
        assertThat(read.bodyEncoding()).isEqualTo(BodyEncoding.TEXT);
        assertThat(read.decoded()).isSameAs(decoded);
    }

    @Test
    void aRecordThatDidNotDecodeIsLeftAsItWas() {
        BrowsedMessage wire = browsed(DecodedRecordView.undecoded("no-schema-id"));

        assertThat(wire.readAsDecoded()).isSameAs(wire);
    }

    @Test
    void aRecordWithNoSchemaIsLeftAsItWas() {
        BrowsedMessage wire = browsed(null);

        assertThat(wire.readAsDecoded()).isSameAs(wire);
    }
}
