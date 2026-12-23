package io.github.sudoitir.rahdar.system.rabbitmq;

import static io.github.sudoitir.rahdar.system.rabbitmq.RabbitMqFixtures.resource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Hidden;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Which virtual hosts are called hidden, and how that is said (ADR-0304). */
class RabbitMqListVisibilityTest {

    private static final UUID CLUSTER = UUID.randomUUID();

    private int looks;

    /** The virtual hosts of each look, and those of them that list their default exchange; the last look repeats. */
    private List<Hidden> found(List<List<String>> hosts, List<List<String>> entered) {
        ClusterConnection connection = RabbitMqFixtures.connection(query -> {
            boolean exchanges =
                    RabbitMqIds.EXCHANGE.equals(query.kind().orElseThrow().value());
            List<List<String>> looked = exchanges ? entered : hosts;
            List<String> names = looked.get(Math.min(looks, looked.size() - 1));
            if (exchanges) {
                assertThat(query.namePattern()).contains("amq.direct");
                looks++;
            }
            return names.stream()
                    .map(n -> resource(
                            (exchanges
                                            ? ResourceId.of(RabbitMqIds.EXCHANGE, n, "amq.direct")
                                            : ResourceId.of(RabbitMqIds.VHOST, n))
                                    .format(),
                            Map.of()))
                    .toList();
        });
        BrokerGateway gateway = mock(BrokerGateway.class);
        when(gateway.cluster(CLUSTER)).thenReturn(connection);
        return new RabbitMqListVisibility(gateway).find(CLUSTER).hidden();
    }

    @Test
    void anAccountThatEntersEveryVirtualHostIsAskedOnceAndToldNothing() {
        assertThat(found(List.of(List.of("/", "empty")), List.of(List.of("/", "empty"))))
                .isEmpty();
        assertThat(looks).isEqualTo(1);
    }

    @Test
    void aVirtualHostThatIsMadeOrDeletedMeanwhileIsNotHidden() {
        assertThat(found(
                        List.of(List.of("/", "new", "old"), List.of("/", "new")),
                        List.of(List.of("/"), List.of("/", "new"))))
                .isEmpty();
        assertThat(looks).isEqualTo(2);
    }

    @Test
    void aHiddenVirtualHostIsNamedWithACommandThatIsSafeToPaste() {
        List<Hidden> hidden = found(List.of(List.of("/", "it's $(here)")), List.of(List.of("/")));

        assertThat(hidden).hasSize(2);
        assertThat(hidden.getFirst().lists())
                .contains("SUBSCRIPTION", "DESTINATION", RabbitMqIds.BINDING, RabbitMqIds.POLICY, RabbitMqIds.SHOVEL)
                .contains(RabbitMqIds.FEDERATION_LINK, RabbitMqListVisibility.contentsOf("it's $(here)"))
                .doesNotContain("CONNECTION", "CHANNEL", "CONSUMER", RabbitMqIds.VHOST);
        assertThat(hidden.getFirst().gap().certain()).isTrue();
        assertThat(hidden.getFirst().gap().reason())
                .isEqualTo("1 virtual host is hidden from this account: it's $(here)");
        assertThat(hidden.getFirst().gap().snippet())
                .isEqualTo("rabbitmqctl set_permissions -p 'it'\\''s $(here)' <account> '^$' '^$' '^$'");
        assertThat(hidden.getLast().lists()).containsExactly(RabbitMqIds.VHOST);
        assertThat(hidden.getLast().gap().reason())
                .isEqualTo("This account may not see what 1 virtual host holds: it's $(here)");
    }

    @Test
    void manyHiddenVirtualHostsAreCountedAndTheFirstAreNamed() {
        List<String> many = IntStream.range(10, 35).mapToObj(i -> "v" + i).toList();

        var gap = found(List.of(many), List.of(List.of())).getFirst().gap();

        assertThat(gap.reason()).isEqualTo("25 virtual hosts are hidden from this account: v10, v11, v12 and 22 more");
        assertThat(gap.snippet().lines()).hasSize(21).last().isEqualTo("# and the same for 5 more virtual hosts");
    }
}
