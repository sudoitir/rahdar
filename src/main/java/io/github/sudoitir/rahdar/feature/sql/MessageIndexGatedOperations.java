package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.IndexCreateParams;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.IndexDeleteParams;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.IndexUpdateParams;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.Indexing;
import io.github.sudoitir.rahdar.feature.sql.MessageIndexService.Standing;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeclaration;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated changes to which queues Rahdar stores the messages of. An index keeps message content after the broker has
 * let go of it, so each says so, and for how long. Each names its queue pattern: an approver must
 * know what they decide about. None holds the filter's text, which can quote message values. Recording less, keeping it
 * for less time and deleting an index lose messages, and are destructive.
 */
@Configuration(proxyBeanMethods = false)
class MessageIndexGatedOperations {

    @Bean
    GatedOperation<IndexCreateParams> messageIndexCreateOperation(
            MessageIndexService index, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "message-index.create",
                IndexCreateParams.class,
                _ -> Set.of(Trait.SETTINGS),
                p -> scope(clusters, p.clusterId()),
                p -> "Store the messages of " + p.pattern() + " on " + clusters.labelOf(p.clusterId()) + " for "
                        + days(p.after()),
                p -> rows(clusters, p.clusterId(), p.pattern(), null, p.after()),
                p -> {
                    int matches = index.matchesNow(p);
                    String refusal = index.refusalNow(p);
                    return new Effect(
                            matches,
                            "matching queues or addresses",
                            "new",
                            refusal == null ? stores(p.after()) : stores(p.after()) + " As things are: " + refusal);
                },
                index::replay);
    }

    @Bean
    GatedOperation<IndexUpdateParams> messageIndexUpdateOperation(
            MessageIndexService index, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "message-index.update",
                IndexUpdateParams.class,
                p -> traits(p.losesMessages()),
                p -> scope(clusters, p.clusterId()),
                p -> verb(p) + " storing the messages of " + p.pattern() + " on " + clusters.labelOf(p.clusterId()),
                p -> rows(clusters, p.clusterId(), p.pattern(), p.before(), p.after()),
                p -> {
                    Standing now = index.standing(p);
                    return new Effect(now.messages(), "stored messages", now.state(), detail(p));
                },
                index::replay);
    }

    @Bean
    GatedOperation<IndexDeleteParams> messageIndexDeleteOperation(
            MessageIndexService index, ClusterEnvironmentIndex clusters) {
        return new OperationDeclaration<>(
                "message-index.delete",
                IndexDeleteParams.class,
                _ -> traits(true),
                p -> scope(clusters, p.clusterId()),
                p -> "Delete the stored messages of " + p.pattern() + " on " + clusters.labelOf(p.clusterId())
                        + " and stop storing them",
                p -> rows(clusters, p.clusterId(), p.pattern(), p.before(), null),
                p -> {
                    Standing now = index.standing(p);
                    return new Effect(
                            now.messages(),
                            "stored messages",
                            now.state(),
                            "Every message it stored is deleted from Rahdar. Messages on the broker are not touched.");
                },
                index::replay);
    }

    private static Set<Trait> traits(boolean losesMessages) {
        return losesMessages ? Set.of(Trait.SETTINGS, Trait.DESTRUCTIVE) : Set.of(Trait.SETTINGS);
    }

    private static OperationScope scope(ClusterEnvironmentIndex clusters, UUID clusterId) {
        return OperationScope.cluster(clusterId, clusters.environmentOf(clusterId));
    }

    private static String verb(IndexUpdateParams p) {
        if (p.before().enabled() == p.after().enabled()) {
            return "Change";
        }
        return p.after().enabled() ? "Resume" : "Stop";
    }

    private static String days(Indexing indexing) {
        return indexing.retentionDays() + (indexing.retentionDays() == 1 ? " day" : " days");
    }

    private static String stores(Indexing indexing) {
        return "Rahdar keeps a copy of message content for " + days(indexing)
                + ", also after the broker no longer has the message.";
    }

    private static String detail(IndexUpdateParams p) {
        List<String> said = new ArrayList<>();
        if (p.before().enabled() && !p.after().enabled()) {
            said.add("Messages sent while it is off are not stored.");
        } else if (p.after().enabled()) {
            said.add(stores(p.after()));
        }
        if (p.after().retentionDays() < p.before().retentionDays()) {
            said.add("Stored messages older than " + days(p.after()) + " are deleted.");
        }
        return said.isEmpty() ? null : String.join(" ", said);
    }

    private static List<DisplayRow> rows(
            ClusterEnvironmentIndex clusters, UUID clusterId, String pattern, Indexing before, Indexing after) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of("Cluster", clusters.labelOf(clusterId)));
        rows.add(DisplayRow.of("Queues", pattern));
        rows.add(row("Stores message content for", before, after, MessageIndexGatedOperations::days));
        rows.add(row("Storing", before, after, i -> i.enabled() ? "on" : "off"));
        rows.add(row(
                "Records",
                before,
                after,
                i -> i.mode() == CaptureMode.CAPTURE
                        ? "every message sent, through a tap on the broker"
                        : "what is on the queue every " + i.intervalMs() + " ms"));
        if (captures(before) || captures(after)) {
            rows.add(new DisplayRow(
                    "Only messages matching",
                    before == null ? null : filter(before),
                    after == null ? null : filterAfter(before, after)));
            rows.add(row("Messages held on the broker", before, after, i -> String.valueOf(i.ringSize())));
            rows.add(row("Messages a second at most", before, after, i -> String.valueOf(i.maxRate())));
        }
        rows.add(row("Bytes stored at most", before, after, i -> String.valueOf(i.maxBytes())));
        rows.add(row("Bytes of each body at most", before, after, i -> String.valueOf(i.bodyCapBytes())));
        return ChangedRows.of(rows);
    }

    /** That there is a filter, and not its text, which can quote message values. */
    private static String filter(Indexing indexing) {
        return indexing.filterString() == null ? "no filter" : "a filter";
    }

    private static String filterAfter(Indexing before, Indexing after) {
        boolean another = before != null
                && before.filterString() != null
                && after.filterString() != null
                && !before.filterString().equals(after.filterString());
        return another ? "another filter" : filter(after);
    }

    private static boolean captures(Indexing indexing) {
        return indexing != null && indexing.mode() == CaptureMode.CAPTURE;
    }

    private static DisplayRow row(String label, Indexing before, Indexing after, Function<Indexing, String> value) {
        return new DisplayRow(
                label, before == null ? null : value.apply(before), after == null ? null : value.apply(after));
    }
}
