package io.github.sudoitir.rahdar.feature.sql.web;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue;
import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Evaluation;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.CatalogueColumnView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.CatalogueFunctionView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.ExampleView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.SearchCatalogueView;
import io.github.sudoitir.rahdar.feature.sql.web.SqlViews.WildcardView;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** What the dialect offers, written out for the editor's completion and help. It changes with the dialect only. */
final class SqlCatalogueViews {

    private static final List<String> ALL = List.of("kafka", "artemis", "activemq", "rabbitmq");
    private static final List<String> INDEXED = List.of("artemis", "activemq", "rabbitmq");
    private static final Set<Column> KAFKA_ONLY = Set.of(Column.KEY, Column.PARTITION, Column.TIMESTAMP_TYPE);
    private static final Set<Column> RABBITMQ_ONLY = Set.of(Column.EXCHANGE, Column.ROUTING_KEY);

    private static final List<String> KEYWORDS = List.of(
            "SELECT",
            "FROM",
            "WHERE",
            "AND",
            "OR",
            "NOT",
            "IN",
            "LIKE",
            "ILIKE",
            "BETWEEN",
            "IS",
            "NULL",
            "GROUP BY",
            "ORDER BY",
            "ASC",
            "DESC",
            "LIMIT");

    static final SearchCatalogueView CATALOGUE = new SearchCatalogueView(
            columns(),
            List.of(
                    new CatalogueFunctionView("now", "now()", "The current time; subtract an interval for a window."),
                    new CatalogueFunctionView("lower", "lower(text)", "Lower-cases a value, to compare without case."),
                    new CatalogueFunctionView("upper", "upper(text)", "Upper-cases a value, to compare without case."),
                    new CatalogueFunctionView("count", "COUNT(*)", "Counts the matches; with GROUP BY, per group."),
                    new CatalogueFunctionView(
                            "regex", "regex('pattern')", "In FROM: the queues, topics or streams whose name matches.")),
            KEYWORDS,
            List.of(
                    new WildcardView("artemis", "* is one word, # is any number of words", "orders.*"),
                    new WildcardView("activemq", "* is one word, > is the rest", "orders.>"),
                    new WildcardView("kafka", "* is any run; regex() for a pattern", "regex('orders-.*')"),
                    new WildcardView("rabbitmq", "* is any run; regex() for a pattern", "regex('events-.*')")),
            List.of(
                    new ExampleView(
                            "Errors in the last hour, everywhere",
                            "SELECT * FROM \"*\" WHERE body LIKE '%error%' AND timestamp >= now() - interval '1 hour'",
                            ALL),
                    new ExampleView(
                            "How many messages per cluster", "SELECT COUNT(*) FROM \"*\" GROUP BY cluster", ALL),
                    new ExampleView(
                            "One Kafka key",
                            "SELECT * FROM regex('orders-.*') WHERE key = 'order-42'",
                            List.of("kafka")),
                    new ExampleView(
                            "Kafka records with no key",
                            "SELECT * FROM regex('orders-.*') WHERE key IS NULL ORDER BY partition, offset",
                            List.of("kafka")),
                    new ExampleView(
                            "A routing key on RabbitMQ",
                            "SELECT * FROM regex('events-.*') WHERE routing_key = 'order.created'",
                            List.of("rabbitmq"))));

    private SqlCatalogueViews() {}

    private static List<CatalogueColumnView> columns() {
        return ColumnCatalogue.all().stream()
                .map(c -> new CatalogueColumnView(
                        c.sqlName(),
                        c.type().name().toLowerCase(Locale.ROOT),
                        systems(c),
                        c.evaluation() == Evaluation.PUSHDOWN,
                        c.description()))
                .toList();
    }

    private static List<String> systems(Column column) {
        if (column == Column.OFFSET) {
            return List.of("kafka", "rabbitmq");
        }
        if (KAFKA_ONLY.contains(column)) {
            return List.of("kafka");
        }
        if (RABBITMQ_ONLY.contains(column)) {
            return List.of("rabbitmq");
        }
        return column.indexOnly() ? INDEXED : ALL;
    }
}
