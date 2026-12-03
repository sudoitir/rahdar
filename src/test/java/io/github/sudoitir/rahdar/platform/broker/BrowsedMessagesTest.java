package io.github.sudoitir.rahdar.platform.broker;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.NodeId;
import io.github.sudoitir.openbroker.messaging.Blob;
import io.github.sudoitir.openbroker.messaging.Message;
import io.github.sudoitir.openbroker.messaging.MessageBody;
import io.github.sudoitir.openbroker.messaging.MessageHeaders;
import io.github.sudoitir.openbroker.messaging.MessageRef;
import io.github.sudoitir.openbroker.messaging.PropertyValue;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.Shard;
import io.github.sudoitir.rahdar.platform.broker.BrowsedMessages.Header;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** A Kafka record's headers reach the views as a list of their own, text or base64, without the driver's fields. */
class BrowsedMessagesTest {

    private static Message record(Map<String, PropertyValue> properties) {
        return new Message(
                new MessageRef(ResourceId.of("kafka.topic", "orders"), Shard.node(NodeId.of("n")), "7"),
                MessageHeaders.empty(),
                properties,
                MessageBody.of(new byte[] {'x'}),
                Set.of(),
                Map.of());
    }

    private static Map<String, Object> governed(BrowsedMessage m) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.putAll(m.stringProperties());
        out.putAll(m.longProperties());
        return out;
    }

    @Test
    void aTextHeaderIsTextAndABinaryOneIsBase64() {
        Map<String, PropertyValue> properties = new LinkedHashMap<>();
        properties.put("tenant", new PropertyValue.OfString("eu"));
        properties.put("blob", new PropertyValue.OfBytes(Blob.of(new byte[] {(byte) 0xff, (byte) 0xfe, 0x01})));
        properties.put(
                "utf8", new PropertyValue.OfBytes(Blob.of("héllo".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        BrowsedMessage m = BrowsedMessages.of(record(properties));

        assertThat(BrowsedMessages.headers(m, governed(m)))
                .containsExactlyInAnyOrder(
                        new Header("tenant", "eu", BodyEncoding.TEXT),
                        new Header("blob", "//4B", BodyEncoding.BASE64),
                        new Header("utf8", "héllo", BodyEncoding.TEXT));
    }

    @Test
    void theDriversFixedFieldsAreNotTheProducersHeaders() {
        BrowsedMessage m = BrowsedMessages.of(record(Map.of(
                "openbroker.origin.topic", new PropertyValue.OfString("orders"),
                "trace", new PropertyValue.OfString("abc"))));

        assertThat(BrowsedMessages.headers(m, governed(m)))
                .extracting(Header::name)
                .isEqualTo(List.of("trace"));
    }
}
