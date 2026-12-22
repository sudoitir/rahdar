package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.Dispatch;
import io.github.sudoitir.openbroker.access.Assessment;
import io.github.sudoitir.openbroker.kafka.connect.ConfigChange;
import io.github.sudoitir.openbroker.kafka.connect.ConfigValue;
import io.github.sudoitir.openbroker.kafka.connect.ConnectCatalog;
import io.github.sudoitir.openbroker.kafka.connect.Connector;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorPreview;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorState;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorTask;
import io.github.sudoitir.openbroker.kafka.connect.Connectors;
import io.github.sudoitir.openbroker.kafka.connect.Trace;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.clusters.ClustersProblems;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionEntity;
import io.github.sudoitir.rahdar.system.kafka.internal.persistence.KafkaConnectionRepository;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectConfigEntry;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectPluginView;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorChangeRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorDetail;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorErrorRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorList;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorPreviewView;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.TaskView;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * A Kafka cluster's Connect connectors, read through the driver's Connect facet (ADR-0265). The URL it dials is the one
 * stored for the cluster and is checked against the endpoint policy before every call, so a name that now resolves
 * somewhere the policy refuses is refused before any request is sent. A secret value is masked by the driver on every
 * read path and never reaches this class.
 */
@Service
@RequiredArgsConstructor
public class KafkaConnectors {

    /** How many connectors a list holds unless asked for another number: it has no next page, so more than a page. */
    static final int DEFAULT_SIZE = 200;

    private static final String REBALANCING = "connect.rebalancing";

    private final BrokerGateway gateway;
    private final ClusterAccessGuard access;
    private final KafkaConnectionRepository connections;
    private final EndpointPolicy endpointPolicy;
    private final Clock clock;

    /** When each cluster's Connect endpoint last answered this replica. */
    private final Map<UUID, Instant> lastSeen = new ConcurrentHashMap<>();

    public ConnectorList list(UUID clusterId, String state, String q, Integer size) {
        int cap = CursorPage.size(size == null ? DEFAULT_SIZE : size);
        access.requireClusterOrForbid(clusterId, KafkaModule.CONNECTOR_READ);
        try {
            ConnectCatalog catalog = open(clusterId);
            Assessment assessment = catalog.capability();
            if (assessment.status() == Assessment.Status.UNKNOWN) {
                return unreachable(clusterId, safe(assessment.reason(), MAX_LINE));
            }
            requireAvailable(assessment);
            Connectors found = catalog.connectors(cap);
            lastSeen.put(clusterId, clock.instant());
            List<ConnectorRow> rows = found.items().stream()
                    .filter(c ->
                            state == null || state.isBlank() || c.state().name().equalsIgnoreCase(state))
                    .filter(c -> q == null
                            || q.isBlank()
                            || c.name().toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT)))
                    .map(KafkaConnectors::row)
                    .toList();
            return new ConnectorList(true, null, lastSeen.get(clusterId), rows, found.truncated(), rows.size());
        } catch (EndpointRefusedException e) {
            return unreachable(clusterId, "Refused by the endpoint policy: " + e.getMessage());
        } catch (BrokerException e) {
            RuntimeException problem = translate(e);
            if (problem instanceof KafkaProblemException p && p.type() == KafkaProblems.CONNECT_UNREACHABLE) {
                return unreachable(clusterId, safe(e.getMessage(), MAX_LINE));
            }
            throw problem;
        }
    }

    public ConnectorDetail detail(UUID clusterId, String name) {
        access.requireClusterOrForbid(clusterId, KafkaModule.CONNECTOR_READ);
        Connector connector = call(clusterId, catalog -> catalog.connector(name));
        return detail(connector);
    }

    public List<ConnectPluginView> plugins(UUID clusterId) {
        access.requireClusterOrForbid(clusterId, KafkaModule.CONNECTOR_READ);
        return call(clusterId, ConnectCatalog::plugins).stream()
                .map(p -> new ConnectPluginView(p.className(), p.type().name().toLowerCase(Locale.ROOT), p.version()))
                .toList();
    }

    private ConnectorList unreachable(UUID clusterId, String reason) {
        return new ConnectorList(false, reason, lastSeen.get(clusterId), List.of(), false, 0);
    }

    /**
     * The cluster's Connect facet, after the endpoint policy checked the stored URL again. A name that resolved to an
     * allowed address at registration and to a refused one now never gets a request.
     */
    ConnectCatalog open(UUID clusterId) {
        String url = connections
                .findById(clusterId)
                .map(KafkaConnectionEntity::getConnectUrl)
                .filter(u -> !u.isBlank())
                .orElseThrow(() -> new ConflictException(
                        ClustersProblems.FEATURE_UNAVAILABLE,
                        "No Kafka Connect endpoint is registered for this cluster. Add one in the cluster's"
                                + " connection settings."));
        endpointPolicy.requireAtConnect("connectUrl", url);
        ClusterConnection connection = gateway.cluster(clusterId);
        return connection
                .unwrap(ConnectCatalog.class)
                .orElseThrow(() -> new KafkaProblemException(
                        KafkaProblems.CONNECT_UNREACHABLE, "This system has no Kafka Connect."));
    }

    /** An endpoint that is not this cluster's, or refuses the credential, is not available; it is not down. */
    private static void requireAvailable(Assessment assessment) {
        if (assessment.status() == Assessment.Status.UNAVAILABLE) {
            throw new ConflictException(ClustersProblems.FEATURE_UNAVAILABLE, safe(assessment.reason(), MAX_LINE));
        }
    }

    /** One call to the facet, with an unreachable or unavailable endpoint and the driver's refusals as problems. */
    <T> T call(UUID clusterId, Function<ConnectCatalog, T> call) {
        try {
            ConnectCatalog catalog = open(clusterId);
            Assessment assessment = catalog.capability();
            requireAvailable(assessment);
            if (assessment.status() == Assessment.Status.UNKNOWN) {
                throw new KafkaProblemException(KafkaProblems.CONNECT_UNREACHABLE, safe(assessment.reason(), MAX_LINE));
            }
            T answer = call.apply(catalog);
            lastSeen.put(clusterId, clock.instant());
            return answer;
        } catch (BrokerException e) {
            throw translate(e);
        }
    }

    /** The driver's refusals of a Connect call as the problems Rahdar answers. */
    static RuntimeException translate(BrokerException e) {
        return switch (e.status()) {
            case NOT_FOUND ->
                new KafkaProblemException(
                        KafkaProblems.CONNECTOR_NOT_FOUND, "There is no connector with that name. " + said(e), e);
            case ALREADY_EXISTS ->
                new KafkaProblemException(
                        KafkaProblems.CONNECTOR_EXISTS, "A connector with that name already exists. " + said(e), e);
            case INVALID_ARGUMENT ->
                new KafkaProblemException(
                        KafkaProblems.INVALID_CONNECTOR_CONFIG,
                        "The Connect cluster refused the settings: " + safe(e.getMessage(), MAX_LINE),
                        e);
            case UNAVAILABLE -> {
                if (e.dispatch() == Dispatch.IN_DOUBT) {
                    yield new KafkaProblemException(
                            KafkaProblems.CONNECTOR_IN_DOUBT,
                            "The Connect cluster did not confirm the change, so it may or may not have been applied. "
                                    + said(e),
                            e);
                }
                if ("true".equals(e.info().metadata().get(REBALANCING))) {
                    yield new KafkaProblemException(
                            KafkaProblems.CONNECT_REBALANCING,
                            "The Connect cluster is rebalancing; try again in a moment. " + said(e),
                            e);
                }
                yield new KafkaProblemException(
                        KafkaProblems.CONNECT_UNREACHABLE,
                        "The Connect cluster could not be reached or did not answer properly. " + said(e),
                        e);
            }
            default -> KafkaFailures.translate(e);
        };
    }

    /** What Connect itself said, after the plain words, so the technical status is there but not first. */
    private static String said(BrokerException e) {
        return "Connect said: " + safe(e.getMessage(), MAX_LINE);
    }

    // ---- views --------------------------------------------------------------------------------------------------

    static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    static ConnectorRow row(Connector c) {
        return new ConnectorRow(
                c.name(),
                lower(c.type()),
                c.plugin(),
                lower(c.state()),
                c.worker(),
                c.tasks().size(),
                count(c, ConnectorState.RUNNING),
                count(c, ConnectorState.FAILED),
                error(c));
    }

    private static int count(Connector c, ConnectorState state) {
        return (int) c.tasks().stream().filter(t -> t.state() == state).count();
    }

    /** The first line of the connector's own failure, or of the first failed task's. */
    private static String error(Connector c) {
        Optional<Trace> trace = c.trace();
        if (trace.isEmpty()) {
            trace = c.tasks().stream()
                    .filter(t -> t.state() == ConnectorState.FAILED)
                    .flatMap(t -> t.trace().stream())
                    .findFirst();
        }
        return trace.map(t -> safe(t.text().lines().findFirst().orElse(""), MAX_LINE))
                .orElse(null);
    }

    static ConnectorDetail detail(Connector c) {
        ConnectorRow row = row(c);
        Topics topics = topicsOf(c);
        List<ConnectConfigEntry> config = c.config().entrySet().stream()
                .map(e -> entry(e.getKey(), e.getValue()))
                .toList();
        return new ConnectorDetail(
                row.name(),
                row.type(),
                row.plugin(),
                row.state(),
                row.worker(),
                row.tasksTotal(),
                row.tasksRunning(),
                row.tasksFailed(),
                row.error(),
                c.trace().map(t -> safe(t.text(), Integer.MAX_VALUE)).orElse(null),
                c.trace().map(Trace::truncated).orElse(false),
                c.tasks().stream().map(KafkaConnectors::task).toList(),
                config,
                topics.names(),
                topics.note(),
                c.etag());
    }

    static TaskView task(ConnectorTask t) {
        return new TaskView(
                t.id(),
                lower(t.state()),
                t.worker(),
                t.trace().map(trace -> safe(trace.text(), Integer.MAX_VALUE)).orElse(null));
    }

    static ConnectConfigEntry entry(String key, ConfigValue value) {
        return switch (value) {
            case ConfigValue.Plain plain -> new ConnectConfigEntry(key, plain.value(), false, false);
            case ConfigValue.Masked _ -> new ConnectConfigEntry(key, null, true, false);
            case ConfigValue.Reference ref -> new ConnectConfigEntry(key, ref.text(), false, true);
        };
    }

    /** What a change would do, in rows, words and the etag; no secret value is in it. */
    static ConnectorPreviewView previewView(String action, String name, ConnectorPreview p, boolean destructive) {
        List<ConnectorChangeRow> changes = new ArrayList<>();
        long settings = 0;
        long secrets = 0;
        for (ConfigChange change : p.changes()) {
            boolean masked = change.before().orElse(null) instanceof ConfigValue.Masked
                    || change.after().orElse(null) instanceof ConfigValue.Masked;
            changes.add(new ConnectorChangeRow(
                    change.key(), shown(change.before()), shown(change.after()), masked, lower(change.kind())));
            if (change.kind() != ConfigChange.Kind.UNCHANGED) {
                if (masked) {
                    secrets++;
                } else {
                    settings++;
                }
            }
        }
        List<String> words = new ArrayList<>(p.effects().stream()
                .map(KafkaConnectors::singular)
                .map(s -> safe(s, MAX_LINE))
                .toList());
        if (("create".equals(action) || "update".equals(action)) && settings + secrets > 0) {
            words.add(changing(settings, secrets));
        }
        return new ConnectorPreviewView(
                action,
                name,
                changes,
                p.errors().stream()
                        .map(e -> new ConnectorErrorRow(e.key(), safe(e.message(), MAX_LINE)))
                        .toList(),
                p.valid(),
                p.tasks().stream().map(KafkaConnectors::task).toList(),
                p.topics(),
                words,
                destructive,
                p.preview().etag());
    }

    /** {@code Changes 2 settings and 1 secret.}, {@code Changes 1 setting.} */
    private static String changing(long settings, long secrets) {
        String text = "Changes " + count(settings, "setting");
        return secrets == 0 ? text + "." : text + " and " + count(secrets, "secret") + ".";
    }

    private static String count(long n, String noun) {
        return n + " " + noun + (n == 1 ? "" : "s");
    }

    /** The driver words a count as {@code 1 tasks}; one reads as one. */
    /** The longest line of a failure this class puts in a sentence. */
    static final int MAX_LINE = 300;

    /**
     * Text from Connect or a connector's failure, as it may leave Rahdar. The driver scrubs the secrets it knows of
     * (the connector's masked settings and the endpoint credential), but a password written in a URL or a message
     * is not one of those, so the text is masked by its shape too, and cut.
     */
    static String safe(String text, int max) {
        String redacted = SecretRedactor.redact(text);
        return redacted == null || redacted.length() <= max ? redacted : redacted.substring(0, max) + "...";
    }

    static String singular(String sentence) {
        return sentence.replaceAll("\\b1 (failed )?tasks\\b", "1 $1task");
    }

    /** The topics a connector reports, or the ones its settings name, said to come from the settings. */
    private record Topics(List<String> names, String note) {}

    private static Topics topicsOf(Connector c) {
        String note = c.topicsNote().orElse(null);
        if (!c.topics().isEmpty()) {
            return new Topics(c.topics(), note);
        }
        String named = plain(c, "topics");
        if (named != null) {
            List<String> names = Arrays.stream(named.split(","))
                    .map(String::trim)
                    .filter(t -> !t.isEmpty())
                    .toList();
            return new Topics(names, "Not reported yet; the topics are from the settings.");
        }
        String pattern = plain(c, "topics.regex");
        if (pattern != null) {
            return new Topics(
                    List.of(pattern), "Not reported yet; this is the pattern in the settings (topics.regex).");
        }
        return new Topics(c.topics(), note);
    }

    private static String plain(Connector c, String key) {
        return c.config().get(key) instanceof ConfigValue.Plain p && !p.value().isBlank() ? p.value() : null;
    }

    private static String shown(Optional<ConfigValue> value) {
        return value.map(v -> switch (v) {
                    case ConfigValue.Plain plain -> plain.value();
                    case ConfigValue.Masked _ -> null;
                    case ConfigValue.Reference ref -> ref.text();
                })
                .orElse(null);
    }
}
