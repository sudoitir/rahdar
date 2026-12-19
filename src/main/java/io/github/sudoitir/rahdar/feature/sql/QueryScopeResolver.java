package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.messages.ColumnCatalogue;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Literal;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Operator;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Predicate;
import io.github.sudoitir.rahdar.feature.messages.FilterAst.Term;
import io.github.sudoitir.rahdar.feature.messages.MessagePermissions;
import io.github.sudoitir.rahdar.feature.messages.Truth;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.ClusterName;
import io.github.sudoitir.rahdar.feature.sql.QueryAst.PatternKind;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Edit;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Fix;
import io.github.sudoitir.rahdar.feature.sql.QueryMark.Severity;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterKinds;
import io.github.sudoitir.rahdar.platform.clusters.RegisteredCluster;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Chooses the clusters a search reads, for the person who asked (design 5 of the message-search change).
 *
 * <p>The registry is partitioned three ways, never refused as a whole: the clusters the caller may <em>see</em>
 * (they hold {@code cluster:read}), of those the ones they may <em>read</em> messages on (for the pattern the query
 * names), and the rest, <em>not readable</em>. A cluster the query leaves out with a {@code cluster} or
 * {@code system} predicate is in none of them. The predicate is evaluated over the whole boolean tree, so a cluster
 * under {@code OR} or {@code NOT} narrows the set the same way a plain list does.
 *
 * <p>A name that is outside the visible set is reported as {@code UNKNOWN_CLUSTER} with the same message, code and
 * range as a name that exists nowhere: the answer never says whether another person can see a cluster of that name.
 * Nothing here reads a broker or the index.
 */
@Component
@RequiredArgsConstructor
public class QueryScopeResolver {

    static final String UNKNOWN_CLUSTER = "UNKNOWN_CLUSTER";
    static final String CLUSTER_NOT_READABLE = "CLUSTER_NOT_READABLE";

    private final ClusterDirectory directory;
    private final ClusterAccessGuard access;
    private final ClusterKinds kinds;

    /** One cluster as the scope names it. */
    public record ScopedCluster(UUID id, String name, String system) {}

    /** How the query chose its clusters: all of them, a list it spells out, or something only evaluation can tell. */
    public enum Kind {
        ALL,
        LIST,
        CUSTOM
    }

    /**
     * @param kind how the query chose
     * @param searched the clusters the caller may read that the query includes
     * @param notReadable the clusters the caller sees and may not read, that the query includes
     * @param hiddenNamed how many names the query spells that the caller cannot see; never the names
     * @param marks an {@code UNKNOWN_CLUSTER} error per such name and a {@code CLUSTER_NOT_READABLE} warning per named
     *     cluster the caller may not read
     */
    public record Scope(
            Kind kind,
            List<ScopedCluster> searched,
            List<ScopedCluster> notReadable,
            int hiddenNamed,
            List<QueryMark> marks) {}

    /** The scope of a query for the current caller. Only meaningful on a request thread. */
    public Scope resolve(QueryAst ast) {
        List<ScopedCluster> visible = new ArrayList<>();
        for (RegisteredCluster cluster : directory.clusters()) {
            if (access.holds(cluster.getId(), Permissions.CLUSTER_READ)) {
                visible.add(new ScopedCluster(cluster.getId(), cluster.getName(), kinds.systemId(cluster.getId())));
            }
        }
        Set<String> visibleNames = visible.stream().map(ScopedCluster::name).collect(Collectors.toSet());

        List<ScopedCluster> searched = new ArrayList<>();
        List<ScopedCluster> notReadable = new ArrayList<>();
        for (ScopedCluster cluster : visible) {
            if (included(ast.where(), cluster)) {
                (mayRead(cluster, ast) ? searched : notReadable).add(cluster);
            }
        }
        List<QueryMark> marks = new ArrayList<>();
        int hidden = namedMarks(ast, visible, visibleNames, notReadable, marks);
        return new Scope(
                kind(ast.where()), List.copyOf(searched), List.copyOf(notReadable), hidden, List.copyOf(marks));
    }

    /** A cluster is left out only when the predicate is false of it; one it cannot tell stays in. */
    private static boolean included(Predicate where, ScopedCluster cluster) {
        return where == null
                || TargetPredicateEvaluator.evaluateCluster(where, cluster.name(), cluster.system()) != Truth.FALSE;
    }

    /**
     * Whether the caller may read messages on the subscriptions the query names. A regular expression cannot be shown
     * to be covered by a team's name patterns, so it needs the permission on the cluster as a whole.
     */
    private boolean mayRead(ScopedCluster cluster, QueryAst ast) {
        if (ast.patternKind() == PatternKind.REGEX) {
            return access.holds(cluster.id(), MessagePermissions.MESSAGE_READ);
        }
        return access.mayOnAll(
                cluster.id(), ResourceType.SUBSCRIPTION, ast.subscriptionPattern(), MessagePermissions.MESSAGE_READ);
    }

    private int namedMarks(
            QueryAst ast,
            List<ScopedCluster> visible,
            Set<String> visibleNames,
            List<ScopedCluster> notReadable,
            List<QueryMark> marks) {
        Set<String> hidden = new LinkedHashSet<>();
        Map<String, ScopedCluster> notReadableByName =
                notReadable.stream().collect(Collectors.toMap(ScopedCluster::name, c -> c, (a, b) -> a));
        for (ClusterName named : ast.clusterNames()) {
            if (!visibleNames.contains(named.name())) {
                hidden.add(named.name());
                marks.add(unknownCluster(named, visibleNames));
            } else if (notReadableByName.containsKey(named.name())) {
                marks.add(new QueryMark(
                        Severity.WARNING,
                        CLUSTER_NOT_READABLE,
                        "You cannot read messages on '" + named.name() + "', so it is not searched.",
                        named.range(),
                        List.of()));
            }
        }
        return hidden.size();
    }

    /** The one answer for a name that is unseen and a name that does not exist. */
    private static QueryMark unknownCluster(ClusterName named, Set<String> visibleNames) {
        List<Fix> fixes = ColumnCatalogue.nearest(named.name(), visibleNames).stream()
                .limit(3)
                .map(near -> new Fix(
                        "Use " + near,
                        List.of(new Edit(
                                named.range().from(), named.range().to(), "'" + near.replace("'", "''") + "'"))))
                .toList();
        return QueryMark.error(
                UNKNOWN_CLUSTER, "There is no cluster named '" + named.name() + "'.", named.range(), fixes);
    }

    // ---- how the query chose ---------------------------------------------

    private static Kind kind(Predicate where) {
        if (where == null || !refersToCluster(where)) {
            return Kind.ALL;
        }
        List<Predicate> conjuncts = new ArrayList<>();
        flatten(where, conjuncts);
        for (Predicate conjunct : conjuncts) {
            if (refersToCluster(conjunct) && !isNameList(conjunct)) {
                return Kind.CUSTOM;
            }
        }
        return Kind.LIST;
    }

    /** {@code cluster = 'a'} or {@code cluster IN ('a', 'b')}: a list the operator spells out. */
    private static boolean isNameList(Predicate p) {
        return switch (p) {
            case Predicate.Compare compare ->
                isClusterColumn(compare.term())
                        && compare.op() == Operator.EQ
                        && compare.value() instanceof Literal.Str;
            case Predicate.In in -> isClusterColumn(in.term()) && !in.negated();
            default -> false;
        };
    }

    private static boolean isClusterColumn(Term term) {
        return term instanceof Term.ColumnTerm(var column) && column == ColumnCatalogue.Column.CLUSTER;
    }

    private static boolean refersToCluster(Predicate p) {
        return switch (p) {
            case Predicate.And(var parts) -> parts.stream().anyMatch(QueryScopeResolver::refersToCluster);
            case Predicate.Or(var parts) -> parts.stream().anyMatch(QueryScopeResolver::refersToCluster);
            case Predicate.Not(var inner) -> refersToCluster(inner);
            case Predicate.Compare compare -> clusterLevel(compare.term());
            case Predicate.In in -> clusterLevel(in.term());
            case Predicate.IsNull isNull -> clusterLevel(isNull.term());
            case Predicate.Like like -> clusterLevel(like.term());
            case Predicate.Between between -> clusterLevel(between.term());
            case Predicate.Match _ -> false;
        };
    }

    private static boolean clusterLevel(Term term) {
        return switch (term) {
            case Term.ColumnTerm(var column) -> ColumnCatalogue.isClusterLevel(column);
            case Term.CaseFold(var inner, var _) -> clusterLevel(inner);
            default -> false;
        };
    }

    private static void flatten(Predicate p, List<Predicate> into) {
        if (p instanceof Predicate.And(var parts)) {
            parts.forEach(part -> flatten(part, into));
        } else {
            into.add(p);
        }
    }
}
