package io.github.sudoitir.rahdar.feature.messages;

import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.LogPurgeParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageDeleteParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageExpireParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageMoveParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.MessageRetryParams;
import io.github.sudoitir.rahdar.feature.messages.MessageActionParams.QueuePurgeParams;
import io.github.sudoitir.rahdar.feature.messages.MessageService.MessageSendParams;
import io.github.sudoitir.rahdar.feature.messages.MessageService.Outcome;
import io.github.sudoitir.rahdar.feature.messages.MessageService.Reach;
import io.github.sudoitir.rahdar.feature.messages.web.MessageRequests.MessageActionRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews;
import io.github.sudoitir.rahdar.kernel.core.Counts;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.MessageKind;
import io.github.sudoitir.rahdar.platform.clusters.ClusterEnvironmentIndex;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The gated message operations: {@code subscription.purge} and {@code message.move/retry/delete/expire} (ADR-0179). Each is
 * destructive and runs as the requester once approved. Their estimates read the same counts a dry run does, without its
 * audit row, and pin the queue's identity so a queue recreated under the same name is refused when it would run.
 */
@Configuration(proxyBeanMethods = false)
class MessageGatedOperations {

    private static final String LABEL_CLUSTER = "Cluster";

    /** What goes, and from where, before anything else there is to say. A count of 0 may also be one that is not known. */
    private static String deleted(long count, String where, String more) {
        if (count == 0) {
            return more;
        }
        String said = Counts.messages(count) + " in " + where + " will be deleted for good.";
        return more == null ? said : said + " " + more;
    }

    @Bean
    GatedOperation<QueuePurgeParams> queuePurgeOperation(
            MessageService messages, ClusterEnvironmentIndex clusters, ResourceIdTexts ids) {
        return new GatedOperation<>() {
            @Override
            public String type() {
                return "subscription.purge";
            }

            @Override
            public int version() {
                return 2;
            }

            @Override
            public Class<QueuePurgeParams> paramsType() {
                return QueuePurgeParams.class;
            }

            @Override
            public Set<Trait> traits(QueuePurgeParams p) {
                return Set.of(Trait.DESTRUCTIVE);
            }

            @Override
            public ExecutionMode mode() {
                return ExecutionMode.ON_APPROVAL;
            }

            @Override
            public OperationScope scope(QueuePurgeParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(QueuePurgeParams p) {
                return "Purge queue " + p.queue() + " on " + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(QueuePurgeParams p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())));
                rows.add(DisplayRow.of("Queue", p.queue()));
                if (p.id() != null) {
                    rows.add(DisplayRow.of(
                            "Kind", ids.of(p.clusterId()).kindLabel(p.id()).singular()));
                }
                return rows;
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of();
            }

            @Override
            public Effect estimate(QueuePurgeParams p) {
                Reach reach = p.id() == null
                        ? messages.reachOfPurge(p.clusterId(), p.queue(), p.nodeId())
                        : messages.reachOfPurge(p.clusterId(), ResourceId.parse(p.id()));
                String over = messages.overCap(reach.count(), p.override());
                return new Effect(
                        reach.count(),
                        "messages",
                        reach.identity(),
                        deleted(
                                reach.count(),
                                p.queue() + " on " + clusters.labelOf(p.clusterId()),
                                over == null ? reach.detail() : over),
                        reach.countUnknown());
            }

            @Override
            public void replay(QueuePurgeParams p) {
                succeeded(
                        p.id() == null
                                ? messages.purge(p.clusterId(), p.queue(), p.nodeId(), false, p.override())
                                : messages.purge(p.clusterId(), ResourceId.parse(p.id()), false, p.override()));
            }
        };
    }

    @Bean
    GatedOperation<LogPurgeParams> logPurgeOperation(MessageService messages, ClusterEnvironmentIndex clusters) {
        return new GatedOperation<>() {
            @Override
            public String type() {
                return "subscription.purge-log";
            }

            @Override
            public int version() {
                return 1;
            }

            @Override
            public Class<LogPurgeParams> paramsType() {
                return LogPurgeParams.class;
            }

            @Override
            public Set<Trait> traits(LogPurgeParams p) {
                return Set.of(Trait.DESTRUCTIVE);
            }

            @Override
            public ExecutionMode mode() {
                return ExecutionMode.ON_APPROVAL;
            }

            @Override
            public OperationScope scope(LogPurgeParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(LogPurgeParams p) {
                return "Purge " + p.subscription() + " on " + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(LogPurgeParams p) {
                return List.of(
                        DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())),
                        DisplayRow.of("Subscription", p.subscription()));
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of();
            }

            @Override
            public Effect estimate(LogPurgeParams p) {
                Reach reach = messages.reachOfLogPurge(p);
                return new Effect(
                        reach.count(),
                        "records",
                        reach.identity(),
                        p.subscription() + " will skip "
                                + (reach.count() == 0 ? "every record" : Counts.of(reach.count(), "record", "records"))
                                + " it has not read. They stay in the topic.");
            }

            @Override
            public void replay(LogPurgeParams p) {
                succeeded(messages.purgeLog(p.clusterId(), ResourceId.parse(p.subscription()), false));
            }
        };
    }

    @Bean
    GatedOperation<MessageMoveParams> messageMoveOperation(MessageService messages, ClusterEnvironmentIndex clusters) {
        return new Action<>("message.move", MessageAction.MOVE, MessageMoveParams.class, "Move", messages, clusters);
    }

    @Bean
    GatedOperation<MessageRetryParams> messageRetryOperation(
            MessageService messages, ClusterEnvironmentIndex clusters) {
        return new Action<>(
                "message.retry", MessageAction.RETRY, MessageRetryParams.class, "Retry", messages, clusters);
    }

    @Bean
    GatedOperation<MessageDeleteParams> messageDeleteOperation(
            MessageService messages, ClusterEnvironmentIndex clusters) {
        return new Action<>(
                "message.delete", MessageAction.DELETE, MessageDeleteParams.class, "Delete", messages, clusters);
    }

    @Bean
    GatedOperation<MessageExpireParams> messageExpireOperation(
            MessageService messages, ClusterEnvironmentIndex clusters) {
        return new Action<>(
                "message.expire", MessageAction.EXPIRE, MessageExpireParams.class, "Expire", messages, clusters);
    }

    /**
     * {@code message.produce}: one record written to a topic. It removes nothing, so it has no traits and policies
     * select it by type or environment. Its content never appears on the approval screen or in the held row's
     * display: the key, the value and every header value are redacted, and the full request lives only in the
     * sealed payload until it runs or expires. The estimate's state key is the produce's etag, so an approved
     * request whose schema, bindings or partition count moved is refused when it would run.
     */
    @Bean
    GatedOperation<ProduceService.ProduceParams> messageProduceOperation(
            ProduceService produce, ClusterEnvironmentIndex clusters) {
        return new GatedOperation<>() {
            @Override
            public String type() {
                return "message.produce";
            }

            @Override
            public int version() {
                return 1;
            }

            @Override
            public Class<ProduceService.ProduceParams> paramsType() {
                return ProduceService.ProduceParams.class;
            }

            @Override
            public Set<Trait> traits(ProduceService.ProduceParams p) {
                return Set.of();
            }

            @Override
            public ExecutionMode mode() {
                return ExecutionMode.ON_APPROVAL;
            }

            @Override
            public OperationScope scope(ProduceService.ProduceParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(ProduceService.ProduceParams p) {
                return "Produce 1 record to " + ResourceId.parse(p.topic()).name() + " on "
                        + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(ProduceService.ProduceParams p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())));
                rows.add(DisplayRow.of("Topic", ResourceId.parse(p.topic()).name()));
                rows.add(DisplayRow.of(
                        "Partition",
                        p.partition() != null
                                ? p.partition().toString()
                                : p.key() != null && !"NONE".equals(p.key().encoding())
                                        ? "chosen by the key's hash"
                                        : "chosen by the producer"));
                rows.add(DisplayRow.of("Key", describe(p.key())));
                rows.add(DisplayRow.of("Value", describe(p.value())));
                rows.add(DisplayRow.of(
                        "Headers",
                        Integer.toString(p.headers() == null ? 0 : p.headers().size())));
                return rows;
            }

            private static String describe(MessageViews.ProduceSide side) {
                if (side == null || "NONE".equals(side.encoding())) {
                    return "none";
                }
                String text = side.encoding() + ", "
                        + (side.content() == null ? 0 : side.content().length()) + " characters";
                return "REGISTRY".equals(side.encoding())
                        ? text + ", schema version " + (side.version() == null ? "latest" : side.version())
                        : text;
            }

            @Override
            public Set<String> redactedPaths() {
                // The etag is taken of the content too, so a short record could be guessed from it.
                Set<String> paths = new LinkedHashSet<>(Set.of("/key/content", "/value/content", "/etag"));
                for (int i = 0; i < ProduceService.MAX_HEADERS; i++) {
                    paths.add("/headers/" + i + "/value");
                }
                return paths;
            }

            @Override
            public Effect estimate(ProduceService.ProduceParams p) {
                return new Effect(1, "records", produce.etagOf(p), null);
            }

            @Override
            public void replay(ProduceService.ProduceParams p) {
                produce.run(p);
            }
        };
    }

    /**
     * {@code message.send}: one message to a queue, or to what routes it. Like a produce it removes nothing, so it has
     * no traits, and its content is redacted whole: an approver reads where it goes, its kind and its size. It cannot
     * be run by its type. Its own endpoint and tool send a message already, and they alone say when the broker never
     * confirmed one, which decides whether to send it again; and no message passes through the previews every type has.
     */
    @Bean
    GatedOperation<MessageSendParams> messageSendOperation(MessageService messages, ClusterEnvironmentIndex clusters) {
        return new GatedOperation<>() {
            @Override
            public String type() {
                return "message.send";
            }

            @Override
            public int version() {
                return 1;
            }

            @Override
            public Class<MessageSendParams> paramsType() {
                return MessageSendParams.class;
            }

            @Override
            public Set<Trait> traits(MessageSendParams p) {
                return Set.of();
            }

            @Override
            public ExecutionMode mode() {
                return ExecutionMode.ON_APPROVAL;
            }

            @Override
            public OperationScope scope(MessageSendParams p) {
                return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
            }

            @Override
            public String summary(MessageSendParams p) {
                return "Send 1 message to " + p.target() + " on " + clusters.labelOf(p.clusterId());
            }

            @Override
            public List<DisplayRow> display(MessageSendParams p) {
                List<DisplayRow> rows = new ArrayList<>();
                rows.add(DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())));
                rows.add(DisplayRow.of("To", p.target()));
                if (p.routingKey() != null) {
                    rows.add(DisplayRow.of("Routing key", p.routingKey()));
                }
                rows.add(DisplayRow.of(
                        "Body",
                        (p.kind() == MessageKind.BYTES ? "base64" : "text") + ", " + p.bodyLength()
                                + " characters, not shown"));
                rows.add(DisplayRow.of("Headers", Integer.toString(p.headerCount())));
                rows.add(DisplayRow.of("Properties", Integer.toString(p.propertyCount())));
                rows.add(DisplayRow.of("Durable", p.durable() ? "yes" : "no"));
                return rows;
            }

            @Override
            public Set<String> redactedPaths() {
                return Set.of("/content");
            }

            @Override
            public Effect estimate(MessageSendParams p) {
                return new Effect(1, "messages", messages.sendState(p), null);
            }

            @Override
            public void replay(MessageSendParams p) {
                messages.replay(p);
            }
        };
    }

    /**
     * A replay that the broker could not carry out, or not for every message, is a failure of the request, not a
     * success. One that was not confirmed returns: its audit row is in doubt, and that ends the request as unknown.
     */
    private static void succeeded(Attempt<?> attempt) {
        if (attempt instanceof Attempt.Failed<?>(var kind, var detail)) {
            throw new BrokerConnectionException(kind, detail);
        }
        if (attempt instanceof Attempt.Ok<?>(Outcome.Partial partial)
                && partial.unconfirmed().isEmpty()) {
            throw new MessagesPartlyDoneException(partial);
        }
    }

    /** The four selected-message actions, which differ only in their name, verb and parameter class. */
    private record Action<P extends Record & MessageActionParams>(
            String type,
            MessageAction action,
            Class<P> paramsType,
            String verb,
            MessageService messages,
            ClusterEnvironmentIndex clusters)
            implements GatedOperation<P> {

        @Override
        public int version() {
            return 1;
        }

        @Override
        public Set<Trait> traits(P p) {
            return Set.of(Trait.DESTRUCTIVE);
        }

        @Override
        public ExecutionMode mode() {
            return ExecutionMode.ON_APPROVAL;
        }

        @Override
        public OperationScope scope(P p) {
            return OperationScope.cluster(p.clusterId(), clusters.environmentOf(p.clusterId()));
        }

        @Override
        public String summary(P p) {
            return verb + " " + selection(p.request()) + " on queue " + p.queue() + " on "
                    + clusters.labelOf(p.clusterId());
        }

        @Override
        public List<DisplayRow> display(P p) {
            List<DisplayRow> rows = new ArrayList<>();
            rows.add(DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())));
            rows.add(DisplayRow.of("Queue", p.queue()));
            rows.add(DisplayRow.of(verb, selection(p.request())));
            if (p.request().byFilter()) {
                rows.add(DisplayRow.of("Filter", p.request().filter()));
            }
            if (p.request().targetQueue() != null) {
                rows.add(DisplayRow.of("Into queue", p.request().targetQueue()));
            }
            return rows;
        }

        @Override
        public Set<String> redactedPaths() {
            return Set.of();
        }

        @Override
        public Effect estimate(P p) {
            MessageActionRequest request = p.request();
            Reach reach = messages.reach(p.clusterId(), p.queue(), p.nodeId(), action, request);
            String etag = request.byFilter() ? reach.identity() + "|" + request.filter() : reach.identity();
            String over = messages.overCap(reach.count(), p.override());
            return new Effect(
                    reach.count(),
                    "messages",
                    etag,
                    action == MessageAction.DELETE
                            ? deleted(reach.count(), p.queue() + " on " + clusters.labelOf(p.clusterId()), over)
                            : over);
        }

        @Override
        public void replay(P p) {
            succeeded(messages.execute(p.clusterId(), p.queue(), p.nodeId(), action, p.request(), false, p.override()));
        }

        private static String selection(MessageActionRequest request) {
            if (request.byFilter()) {
                return "the messages matching a filter";
            }
            return request.ids().isEmpty() ? "all messages" : request.ids().size() + " messages";
        }
    }
}
