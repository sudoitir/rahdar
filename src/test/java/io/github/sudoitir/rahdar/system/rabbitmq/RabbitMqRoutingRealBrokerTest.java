package io.github.sudoitir.rahdar.system.rabbitmq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import com.rabbitmq.client.AMQP.BasicProperties;
import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** The routing preview names the queues a real RabbitMQ delivers the same message to, for every built-in type. */
@ExtendWith(AdminAuthenticationExtension.class)
class RabbitMqRoutingRealBrokerTest extends PostgresIntegrationTest {

    private static final List<String> QUEUES = List.of(
            "exact", "star", "hash", "mid", "none", "all", "any", "with-x", "number", "present", "far", "spare",
            "policy");

    private static RabbitMqBrokers rabbit;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterRepository clusters;

    private MockMvc mvc;
    private UUID cluster;
    private final String vhost = "routing-" + UUID.randomUUID().toString().substring(0, 8);

    @BeforeAll
    static void startRabbit() {
        rabbit = new RabbitMqBrokers().start();
    }

    @AfterAll
    static void stopRabbit() {
        rabbit.close();
    }

    @BeforeEach
    void register() throws Exception {
        mvc = webAppContextSetup(webContext).build();
        rabbit.vhost(vhost);
        declare();
        MockHttpServletResponse created = mvc.perform(post("/api/v1/clusters")
                        .contentType(APPLICATION_JSON)
                        .content("{\"system\":\"rabbitmq\",\"name\":\"rmq-" + vhost
                                + "\",\"connection\":{\"system\":\"rabbitmq\",\"managementUrls\":[\""
                                + rabbit.managementUrl() + "\"],\"amqpEndpoints\":[\"" + rabbit.amqpEndpoint()
                                + "\"],\"credentials\":{\"username\":\"" + RabbitMqBrokers.USER + "\",\"password\":\""
                                + RabbitMqBrokers.PASSWORD + "\"}}}"))
                .andReturn()
                .getResponse();
        assertThat(created.getStatus()).as(created.getContentAsString()).isEqualTo(201);
        cluster = UUID.fromString(JsonPath.read(created.getContentAsString(), "$.id"));
    }

    @AfterEach
    void unregister() {
        clusters.deleteById(cluster);
    }

    private void declare() throws Exception {
        try (Connection connection = rabbit.connect(vhost);
                Channel channel = connection.createChannel()) {
            for (String queue : QUEUES) {
                channel.queueDeclare(queue, true, false, false, null);
            }
            channel.exchangeDeclare("spares", BuiltinExchangeType.FANOUT, true);
            channel.queueBind("spare", "spares", "");
            channel.exchangeDeclare(
                    "direct", BuiltinExchangeType.DIRECT, true, false, Map.of("alternate-exchange", "spares"));
            channel.queueBind("exact", "direct", "order.created");
            channel.queueBind("none", "direct", "");

            channel.exchangeDeclare("topic", BuiltinExchangeType.TOPIC, true);
            channel.queueBind("star", "topic", "order.*");
            channel.queueBind("hash", "topic", "order.#");
            channel.queueBind("mid", "topic", "#.eu.*");
            channel.queueBind("none", "topic", "*");
            // Two bindings of one queue still deliver one message.
            channel.queueBind("hash", "topic", "#.created");

            channel.exchangeDeclare("headers", BuiltinExchangeType.HEADERS, true);
            channel.queueBind("all", "headers", "", Map.of("region", "eu", "tier", "gold"));
            channel.queueBind("any", "headers", "", Map.of("x-match", "any", "region", "eu", "tier", "gold"));
            channel.queueBind("with-x", "headers", "", Map.of("x-match", "all-with-x", "x-tenant", "a"));
            channel.queueBind("number", "headers", "", Map.of("size", 5));
            Map<String, Object> present = new HashMap<>();
            present.put("region", null);
            channel.queueBind("present", "headers", "", present);

            // Exchanges that lead to each other: a message goes through each once.
            channel.exchangeDeclare("first", BuiltinExchangeType.FANOUT, true);
            channel.exchangeDeclare("second", BuiltinExchangeType.TOPIC, true);
            channel.exchangeBind("second", "first", "");
            channel.exchangeBind("first", "second", "#");
            channel.queueBind("far", "second", "order.#");

            channel.exchangeDeclare("odd", BuiltinExchangeType.DIRECT, true);
            channel.exchangeDeclare("inner", BuiltinExchangeType.FANOUT, true, false, true, null);
            channel.queueBind("far", "inner", "");

            channel.exchangeDeclare("ruled", BuiltinExchangeType.DIRECT, true);
            channel.exchangeDeclare("ruled-spares", BuiltinExchangeType.FANOUT, true);
            channel.queueBind("policy", "ruled-spares", "");
        }
        rabbit.shell("rabbitmqctl set_policy -p " + vhost
                + " --priority 1 --apply-to exchanges alternate '^ruled$' '{\"alternate-exchange\":\"ruled-spares\"}'");
    }

    @Test
    void namesTheQueuesTheBrokerDeliversTo() throws Exception {
        for (String key :
                List.of("order.created", "order", "order.eu.paid", "eu.paid", "other", "", "order.", "a..b")) {
            for (String exchange : List.of("direct", "topic", "first", "second", "ruled")) {
                sameAsDelivered(exchange, key, Map.of());
            }
        }
        for (Map<String, String> headers : List.of(
                Map.<String, String>of(),
                Map.of("region", "eu"),
                Map.of("region", "us"),
                Map.of("region", "eu", "tier", "gold"),
                Map.of("x-tenant", "a"),
                Map.of("size", "5"))) {
            sameAsDelivered("headers", "", headers);
        }
        sameAsDelivered("", "exact", Map.of());
        sameAsDelivered("", "no-such-queue", Map.of());
    }

    @Test
    void anExchangeThatIsNotThereIsNotFound() throws Exception {
        assertThat(ask("missing", "a", Map.of()).getStatus()).isEqualTo(404);
    }

    @Test
    void anInternalExchangeTakesNoMessageAndSaysSo() throws Exception {
        String answer = ask("inner", "a", Map.of()).getContentAsString();

        assertThat(JsonPath.<List<Object>>read(answer, "$.queues")).isEmpty();
        assertThat(JsonPath.<String>read(answer, "$.refused")).contains("inner is internal");
        assertThatThrownBy(() -> delivered("inner", "a", Map.of())).isInstanceOf(Exception.class);
    }

    @Test
    void aPolicyThatCannotBeEvaluatedHereLeavesTheAnswerInDoubt() throws Exception {
        rabbit.shell("rabbitmqctl set_policy -p " + vhost
                + " --apply-to exchanges odd '^od(?P<n>d)$' '{\"alternate-exchange\":\"spares\"}'");

        String answer = ask("odd", "a", Map.of()).getContentAsString();

        assertThat(delivered("odd", "a", Map.of())).containsExactly("spare");
        assertThat(JsonPath.<List<String>>read(answer, "$.unknown[*].code")).containsExactly("POLICY_UNCERTAIN");
        rabbit.shell("rabbitmqctl clear_policy -p " + vhost + " odd");
    }

    private void sameAsDelivered(String exchange, String key, Map<String, String> headers) throws Exception {
        MockHttpServletResponse answer = ask(exchange, key, headers);
        assertThat(answer.getStatus()).as(answer.getContentAsString()).isEqualTo(200);
        List<String> named = JsonPath.read(answer.getContentAsString(), "$.queues[*].name");
        assertThat(JsonPath.<List<Object>>read(answer.getContentAsString(), "$.unknown"))
                .isEmpty();
        assertThat(named)
                .as("exchange '%s', key '%s', headers %s", exchange, key, headers)
                .containsExactlyInAnyOrderElementsOf(delivered(exchange, key, headers));
    }

    private MockHttpServletResponse ask(String exchange, String key, Map<String, String> headers) throws Exception {
        return mvc.perform(post("/api/v1/clusters/{c}/rabbitmq/routing:preview", cluster)
                        .contentType(APPLICATION_JSON)
                        .content(JsonMapper.shared()
                                .writeValueAsString(Map.of(
                                        "vhost", vhost, "exchange", exchange, "routingKey", key, "headers", headers))))
                .andReturn()
                .getResponse();
    }

    /** Publishes the message, and empties the queues it reached. */
    private List<String> delivered(String exchange, String key, Map<String, String> headers) throws Exception {
        try (Connection connection = rabbit.connect(vhost);
                Channel channel = connection.createChannel()) {
            channel.confirmSelect();
            channel.basicPublish(
                    exchange,
                    key,
                    new BasicProperties.Builder()
                            .headers(new HashMap<>(headers))
                            .build(),
                    new byte[] {1});
            channel.waitForConfirmsOrDie(30_000);
            List<String> reached = new ArrayList<>();
            for (String queue : QUEUES) {
                if (channel.queuePurge(queue).getMessageCount() > 0) {
                    reached.add(queue);
                }
            }
            return reached;
        }
    }
}
