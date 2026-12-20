package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue.Column;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.messages.Truth;
import io.github.sudoitir.rahdar.feature.sql.IndexQueryExecutor.ClusterQuery;
import java.util.Collection;
import java.util.List;

/**
 * Turns a condition on {@code cluster} or {@code system} into a condition on the index's cluster id, for a statement
 * that reads several clusters. Each such leaf is evaluated for every cluster in the statement and becomes "the cluster
 * is one of those it is true of", so {@code NOT}, {@code OR} and a list of names all keep their meaning, and a leaf
 * true of no cluster becomes a condition no row meets.
 */
final class ClusterPredicates {

    private ClusterPredicates() {}

    static Predicate rewrite(Predicate predicate, Collection<ClusterQuery> clusters) {
        return switch (predicate) {
            case Predicate.And(var parts) ->
                new Predicate.And(parts.stream().map(p -> rewrite(p, clusters)).toList());
            case Predicate.Or(var parts) ->
                new Predicate.Or(parts.stream().map(p -> rewrite(p, clusters)).toList());
            case Predicate.Not(var inner) -> new Predicate.Not(rewrite(inner, clusters));
            default -> QueryScopeResolver.refersToCluster(predicate) ? ids(predicate, clusters) : predicate;
        };
    }

    private static Predicate ids(Predicate leaf, Collection<ClusterQuery> clusters) {
        List<Literal> matching = clusters.stream()
                .filter(c -> TargetPredicateEvaluator.evaluateCluster(leaf, c.name(), c.system()) == Truth.TRUE)
                .<Literal>map(c -> new Literal.Str(c.clusterId().toString()))
                .toList();
        Term cluster = new Term.ColumnTerm(Column.CLUSTER);
        return matching.isEmpty() ? new Predicate.IsNull(cluster, false) : new Predicate.In(cluster, matching, false);
    }
}
