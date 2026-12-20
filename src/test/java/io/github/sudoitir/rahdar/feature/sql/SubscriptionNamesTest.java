package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class SubscriptionNamesTest {

    private final SqlQueryParser parser = new SqlQueryParser();

    private List<String> match(String sql, String... topics) {
        SubscriptionNames.Names names = SubscriptionNames.of(parser.parse(sql));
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

    @Test
    void aMatchThatSpendsItsStepBudgetIsRefusedAtTheFromClause() {
        String sql = "SELECT * FROM regex('(x+x+)+y')";
        SubscriptionNames.Names names = SubscriptionNames.of(parser.parse(sql), 100);

        assertThatThrownBy(() -> names.matches("x".repeat(500))).isInstanceOfSatisfying(SqlSyntaxException.class, e -> {
            assertThat(e.mark().code()).isEqualTo("REGEX_TOO_COSTLY");
            assertThat(sql.substring(e.mark().range().from(), e.mark().range().to()))
                    .isEqualTo("FROM regex('(x+x+)+y')");
        });
    }
}
