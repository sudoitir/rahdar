package io.github.sudoitir.rahdar.support;

import io.github.sudoitir.rahdar.feature.sql.BrokerQueryExecutor;
import io.github.sudoitir.rahdar.feature.sql.IndexQueryExecutor;
import io.github.sudoitir.rahdar.feature.sql.QueryAst;
import io.github.sudoitir.rahdar.feature.sql.QueryPlan;
import io.github.sudoitir.rahdar.feature.sql.QueryPlanner;
import io.github.sudoitir.rahdar.feature.sql.QueryResult;
import io.github.sudoitir.rahdar.feature.sql.SqlQueryParser;
import java.util.UUID;

/**
 * A search of one cluster, for the real-broker tests: the text is parsed, planned and read by the executor its plan
 * names, with the cost ceiling enforced as the search does. It leaves out what a caller of the API adds (the scope,
 * the permits, the audit), so a test asks only what the system's own read does.
 */
public final class ClusterSearch {

    private final SqlQueryParser parser;
    private final QueryPlanner planner;
    private final BrokerQueryExecutor brokers;
    private final IndexQueryExecutor indexes;

    public ClusterSearch(
            SqlQueryParser parser, QueryPlanner planner, BrokerQueryExecutor brokers, IndexQueryExecutor indexes) {
        this.parser = parser;
        this.planner = planner;
        this.brokers = brokers;
        this.indexes = indexes;
    }

    /** A plan and what reading it returned. */
    public record Executed(QueryPlan plan, QueryResult result) {}

    public Executed run(UUID clusterId, String sql, BrokerQueryExecutor.Sink sink) {
        QueryPlan plan = planner.plan(clusterId, parser.parse(sql));
        planner.enforceCostCeiling(plan);
        QueryResult result = plan.resolvedSource() == QueryAst.Source.INDEX
                ? indexes.execute(clusterId, plan, sink)
                : brokers.execute(clusterId, plan, sink);
        return new Executed(plan, result);
    }
}
