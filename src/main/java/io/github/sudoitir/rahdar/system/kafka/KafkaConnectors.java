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
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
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
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * A Kafka cluster's Connect connectors, read through the driver's Connect facet (ADR-0265). The URL it dials is the one
 * stored for the cluster and is checked against the endpoint policy before every call, so a name that now resolves
 * somewhere the policy refuses is refused before any request is sent. The driver masks the settings that it knows as
 * secrets; what it does not know as one is masked here, before anything leaves the server.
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
    private final SecretVault vault;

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
        return view(clusterId, connector);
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
        return call(clusterId, e -> e, call);
    }

    /** The same for a call whose failure may repeat a value: {@code said} gives it with the words that may be shown. */
    <T> T call(UUID clusterId, UnaryOperator<BrokerException> said, Function<ConnectCatalog, T> call) {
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
            throw translate(said.apply(e));
        }
    }

    /**
     * What stands for the driver's etag outside this server: a keyed digest of it. The driver takes its own of every
     * setting that it does not know as a secret, connection.url with the password in it included, so whoever held it
     * could try passwords until one fits.
     */
    String etag(UUID clusterId, String driver) {
        byte[] bound = (clusterId + "|" + driver).getBytes(StandardCharsets.UTF_8);
        return HexFormat.of().formatHex(vault.digest("connector-etag", bound), 0, 16);
    }

    /** What is hidden in the settings that a connector holds now; nothing when they cannot be read. */
    List<String> hiddenNow(UUID clusterId, String name) {
        try {
            return hiddenIn(call(clusterId, c -> c.connector(name)).config());
        } catch (RuntimeException _) {
            return List.of();
        }
    }

    /** The driver's refusals of a Connect call as the problems Rahdar answers. */
    static RuntimeException translate(BrokerException e) {
        // Whatever its status: a timeout, and a connector that could not be read back after Connect took the change.
        if (e.dispatch() == Dispatch.IN_DOUBT) {
            return new KafkaProblemException(
                    KafkaProblems.CONNECTOR_IN_DOUBT,
                    "The Connect cluster did not confirm the change, so it may or may not have been applied. "
                            + said(e),
                    e);
        }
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
        List<String> hidden = hiddenIn(c.config());
        return new ConnectorRow(
                c.name(),
                lower(c.type()),
                c.plugin(),
                lower(c.state()),
                c.worker(),
                c.tasks().size(),
                count(c, ConnectorState.RUNNING),
                count(c, ConnectorState.FAILED),
                error(c, hidden));
    }

    private static int count(Connector c, ConnectorState state) {
        return (int) c.tasks().stream().filter(t -> t.state() == state).count();
    }

    /** The first line of the connector's own failure, or of the first failed task's. */
    private static String error(Connector c, List<String> hidden) {
        Optional<Trace> trace = c.trace();
        if (trace.isEmpty()) {
            trace = c.tasks().stream()
                    .filter(t -> t.state() == ConnectorState.FAILED)
                    .flatMap(t -> t.trace().stream())
                    .findFirst();
        }
        return trace.map(t -> safe(without(t.text(), hidden).lines().findFirst().orElse(""), MAX_LINE))
                .orElse(null);
    }

    ConnectorDetail view(UUID clusterId, Connector c) {
        ConnectorRow row = row(c);
        List<String> hidden = hiddenIn(c.config());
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
                c.trace()
                        .map(t -> safe(without(t.text(), hidden), Integer.MAX_VALUE))
                        .orElse(null),
                c.trace().map(Trace::truncated).orElse(false),
                c.tasks().stream().map(t -> task(t, hidden)).toList(),
                config,
                topics.names(),
                topics.note(),
                etag(clusterId, c.etag()));
    }

    static TaskView task(ConnectorTask t, List<String> hidden) {
        return new TaskView(
                t.id(),
                lower(t.state()),
                t.worker(),
                t.trace()
                        .map(trace -> safe(without(trace.text(), hidden), Integer.MAX_VALUE))
                        .orElse(null));
    }

    static ConnectConfigEntry entry(String key, ConfigValue value) {
        return switch (value) {
            case ConfigValue.Plain plain -> new ConnectConfigEntry(key, shown(key, plain), hides(key, plain), false);
            case ConfigValue.Masked _ -> new ConnectConfigEntry(key, null, true, false);
            case ConfigValue.Reference ref -> new ConnectConfigEntry(key, ref.text(), false, true);
        };
    }

    /**
     * One setting's change. A hidden value that is sent reads as a change whatever is stored, as the driver has it for the
     * secrets that it knows: calling it unchanged would tell a caller whether a guess is right.
     */
    private static ConnectorChangeRow changeRow(ConfigChange change) {
        String key = change.key();
        ConfigValue before = change.before().orElse(null);
        ConfigValue after = change.after().orElse(null);
        DisplayRow said = new DisplayRow(key, shown(key, before), shown(key, after));
        if (before instanceof ConfigValue.Plain was
                && after instanceof ConfigValue.Plain is
                && !SecretRedactor.isCredentialKey(key)) {
            said = ChangedRows.sent(new DisplayRow(key, was.value(), is.value()), SecretRedactor::redact);
        }
        return new ConnectorChangeRow(
                key, said.from(), said.to(), hides(key, before) || hides(key, after), lower(kind(change)));
    }

    private static ConfigChange.Kind kind(ConfigChange change) {
        boolean sent = change.kind() == ConfigChange.Kind.UNCHANGED
                && change.before().isPresent()
                && hides(change.key(), change.after().orElse(null));
        return sent ? ConfigChange.Kind.CHANGED : change.kind();
    }

    /** Whether a side of the change has a value of which nothing is shown. */
    static boolean wholeSecret(ConnectorChangeRow row) {
        return row.masked()
                && (row.before() == null && !"added".equals(row.change())
                        || row.after() == null && !"removed".equals(row.change()));
    }

    /** What a change would do, in rows, words and the etag; no secret value is in it. {@code sent}: see {@link ConnectWords}. */
    ConnectorPreviewView previewView(
            UUID clusterId, String action, String name, List<String> sent, ConnectorPreview p, boolean destructive) {
        List<String> hidden = new ArrayList<>(hiddenIn(p.changes()));
        if (!p.errors().isEmpty() && KafkaConnectorChanges.UPDATE.equals(action)) {
            // Connect checks the settings that stay as well, and may repeat one of them.
            hidden.addAll(hiddenNow(clusterId, name));
        }
        ConnectWords connect = new ConnectWords(hidden, sent);
        List<ConnectorChangeRow> changes = new ArrayList<>();
        long settings = 0;
        long secrets = 0;
        for (ConfigChange change : p.changes()) {
            ConnectorChangeRow row = changeRow(change);
            changes.add(row);
            if (kind(change) != ConfigChange.Kind.UNCHANGED) {
                if (wholeSecret(row)) {
                    secrets++;
                } else {
                    settings++;
                }
            }
        }
        // The driver then says that nothing changes, which would answer the guess after all.
        boolean allSentAsStored =
                settings + secrets > 0 && p.changes().stream().allMatch(c -> c.kind() == ConfigChange.Kind.UNCHANGED);
        List<String> effects = allSentAsStored
                ? List.of("Restarts the connector's " + p.tasks().size() + " tasks with the new settings.")
                : p.effects();
        List<String> words = new ArrayList<>(effects.stream()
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
                        .map(e -> new ConnectorErrorRow(e.key(), safe(connect.about(e.key(), e.message()), MAX_LINE)))
                        .toList(),
                p.valid(),
                p.tasks().stream().map(t -> task(t, hidden)).toList(),
                p.topics(),
                words,
                destructive,
                etag(clusterId, p.preview().etag()));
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

    /**
     * A setting as it may leave the server. The driver hides what the connector or a name marks as a secret; an account or a
     * password inside another value is masked here, by the rule that the approval gate has. {@code null} when nothing of it
     * is shown, or there is no value.
     */
    static String shown(String key, ConfigValue value) {
        return switch (value) {
            case null -> null;
            case ConfigValue.Plain plain ->
                SecretRedactor.isCredentialKey(key) ? null : SecretRedactor.redact(plain.value());
            case ConfigValue.Masked _ -> null;
            case ConfigValue.Reference ref -> ref.text();
        };
    }

    // ---- what no text may repeat ----

    static List<String> hiddenIn(Map<String, ConfigValue> config) {
        return config.entrySet().stream()
                .flatMap(e -> hiddenIn(e.getKey(), e.getValue()))
                .toList();
    }

    /** The same for settings that were sent and that nobody has classified yet. */
    static List<String> hiddenOf(Map<String, String> settings) {
        return settings.entrySet().stream()
                .flatMap(e -> hiddenIn(e.getKey(), new ConfigValue.Plain(e.getValue())))
                .toList();
    }

    static List<String> hiddenIn(List<ConfigChange> changes) {
        return changes.stream()
                .flatMap(c -> Stream.of(c.before(), c.after())
                        .flatMap(Optional::stream)
                        .flatMap(value -> hiddenIn(c.key(), value)))
                .toList();
    }

    /** The hidden parts of a value, and of an account in an address the password alone as well. */
    private static Stream<String> hiddenIn(String key, ConfigValue value) {
        if (!(value instanceof ConfigValue.Plain plain) || !hides(key, plain)) {
            return Stream.empty();
        }
        String shown = shown(key, plain);
        List<String> parts = shown == null ? List.of(plain.value()) : ChangedRows.hiddenParts(plain.value(), shown);
        return parts.stream()
                .flatMap(part -> Stream.of(part, part.substring(part.indexOf(':') + 1)))
                .filter(part -> !part.isBlank());
    }

    /**
     * The text without these values. Connect repeats a value bare, so its shape does not give it away. A short one goes
     * only where it stands as a word of its own, so it does not eat ordinary text.
     */
    static String without(String text, List<String> hidden) {
        if (text == null) {
            return null;
        }
        String out = text;
        for (String value : hidden.stream()
                .distinct()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList()) {
            out = value.length() >= 4
                    ? out.replace(value, SecretRedactor.MASK)
                    : out.replaceAll(
                            "(?<!\\w)" + Pattern.quote(value) + "(?!\\w)",
                            Matcher.quoteReplacement(SecretRedactor.MASK));
        }
        return out;
    }

    static BrokerException without(BrokerException e, List<String> hidden) {
        return saying(e, without(e.getMessage(), hidden));
    }

    /** The same failure in other words. */
    static BrokerException saying(BrokerException e, String said) {
        if (Objects.equals(said, e.getMessage())) {
            return e;
        }
        BrokerException clean =
                new BrokerException(e.status(), e.info(), e.dispatch(), e.node().orElse(null), said);
        clean.setStackTrace(e.getStackTrace());
        return clean;
    }

    /** Whether a part of the value, or all of it, is not shown. */
    static boolean hides(String key, ConfigValue value) {
        return value instanceof ConfigValue.Masked
                || value instanceof ConfigValue.Plain plain && !plain.value().equals(shown(key, plain));
    }
}
