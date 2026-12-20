package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class SubscriptionNamesTest {

    private final SqlQueryParser parser = new SqlQueryParser();

    private List<String> match(String sql, String... topics) {
        SubscriptionNames.Names names = SubscriptionNames.of(parser.parse(sql), null);
        return java.util.Arrays.stream(topics).filter(names::matches).toList();
    }

    @Test
    void aRegexIsSearchedInEveryNameOfAKafkaLikeTopicList() {
        List<String> topics = List.of("orders.eu", "orders.us", "payments", "audit.orders", "__consumer_offsets");

        assertThat(match("SELECT * FROM regex('^orders\\.')", topics.toArray(String[]::new)))
                .containsExactly("orders.eu", "orders.us");
        assertThat(match("SELECT * FROM regex('orders')", topics.toArray(String[]::new)))
                .containsExactly("orders.eu", "orders.us", "audit.orders");
        assertThat(match("SELECT * FROM regex('^__')", topics.toArray(String[]::new)))
                .containsExactly("__consumer_offsets");
    }

    @Test
    void aWildcardStillMeansTheWildcardNotAnExpression() {
        assertThat(match("SELECT * FROM \"orders.*\"", "orders.eu", "orders", "xorders.eu"))
                .containsExactly("orders.eu");
    }

    private List<String> on(String system, String sql, String... names) {
        SubscriptionNames.Names matching = SubscriptionNames.of(parser.parse(sql), system);
        return java.util.Arrays.stream(names).filter(matching::matches).toList();
    }

    @Test
    void aLoneStarIsEveryNameOnEverySystem() {
        for (String system : List.of("artemis", "activemq", "kafka", "rabbitmq")) {
            assertThat(on(system, "SELECT * FROM *", "orders.deep", "payments", "a.b.c"))
                    .as(system)
                    .containsExactly("orders.deep", "payments", "a.b.c");
        }
    }

    @Test
    void activeMqClassicReadsStarAsOneSegmentAndGreaterThanAsTheRest() {
        String[] queues = {"orders.deep", "orders.in.eu", "orders", "payments"};

        assertThat(on("activemq", "SELECT * FROM orders.*", queues)).containsExactly("orders.deep");
        assertThat(on("activemq", "SELECT * FROM orders.>", queues)).containsExactly("orders.deep", "orders.in.eu");
        assertThat(on("activemq", "SELECT * FROM >", queues)).containsExactly(queues);
    }

    @Test
    void kafkaAndRabbitMqReadStarAsAnyCharacters() {
        String[] topics = {"orders.eu", "orders.eu.dlq", "payments"};

        assertThat(on("kafka", "SELECT * FROM orders.*", topics)).containsExactly("orders.eu", "orders.eu.dlq");
        assertThat(on("rabbitmq", "SELECT * FROM \"*.dlq\"", topics)).containsExactly("orders.eu.dlq");
    }

    @Test
    void artemisKeepsStarAsOneWordAndHashAsAnyNumberOfWords() {
        String[] queues = {"orders.eu", "orders.eu.dlq", "payments"};

        assertThat(on("artemis", "SELECT * FROM orders.*", queues)).containsExactly("orders.eu");
        assertThat(on("artemis", "SELECT * FROM orders.#", queues)).containsExactly("orders.eu", "orders.eu.dlq");
    }

    @Test
    void aMatchThatSpendsItsStepBudgetIsRefusedAtTheFromClause() {
        String sql = "SELECT * FROM regex('(x+x+)+y')";
        SubscriptionNames.Names names = SubscriptionNames.of(parser.parse(sql), null, 100);

        assertThatThrownBy(() -> names.matches("x".repeat(500))).isInstanceOfSatisfying(SqlSyntaxException.class, e -> {
            assertThat(e.mark().code()).isEqualTo("REGEX_TOO_COSTLY");
            assertThat(sql.substring(e.mark().range().from(), e.mark().range().to()))
                    .isEqualTo("FROM regex('(x+x+)+y')");
        });
    }
}
