package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.AccountUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.ActiveMqNode;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.KafkaOAuth;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.ActiveMqConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.ArtemisConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.Connection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.KafkaConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.RabbitMqConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest.UnknownConnection;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.ActiveMqConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.KafkaConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.UpdateClusterRequest.RabbitMqConnectionUpdate;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ActiveMqConnectionDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ActiveMqNodeDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterConnectionDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterConnectionView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.KafkaConnectionDetail;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.RabbitMqConnectionDetail;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The rows the gate shows for a cluster registration or edit (ADR-0179): what changes, with a secret shown only as
 * the fact that a new one was given.
 */
final class ClusterDisplays {

    private static final String REDACTED_PASSWORD = "(a new password)";
    private static final String LABEL_CLUSTER = "Cluster";
    private static final String LABEL_ENVIRONMENT = "Environment";
    private static final String LABEL_CORE_ACCOUNT = "Core account";
    private static final String LABEL_ACCOUNT = "Account";
    private static final String LABEL_EXTENSIONS = "OAuth extensions";
    private static final String LABEL_ACCOUNT_SECRET = "Account secret";
    private static final String LABEL_MANAGEMENT_ACCOUNT = "Management account";
    private static final String LABEL_TLS_BUNDLE = "Certificate";
    private static final String SEPARATOR = ", ";
    // Every run is possessive and stops where the next one can start, so a long address is read once.
    private static final Pattern USER_INFO = Pattern.compile("//[^/@,\\s]*+@");
    private static final Pattern PARAMETER = Pattern.compile("([?&][^=&,?]*+=)[^&,]*+");
    private static final List<String> SECRET_NAMES = List.of("password", "secret", "token", "key");

    private ClusterDisplays() {}

    /** What the request reaches the cluster at: its seed URLs or its bootstrap servers. */
    static List<String> targets(RegisterClusterRequest p) {
        return switch (p.connection()) {
            case ArtemisConnection a -> a.seedUrls();
            case KafkaConnection k -> k.bootstrapServers();
            case RabbitMqConnection r -> r.managementUrls();
            case ActiveMqConnection a ->
                a.nodes().stream().map(ActiveMqNode::jolokiaUrl).toList();
            case UnknownConnection _ -> List.of(p.system());
        };
    }

    static List<DisplayRow> register(EnvironmentService environments, RegisterClusterRequest p) {
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of("Name", p.name()));
        rows.add(DisplayRow.of("System", p.system()));
        rows.add(
                DisplayRow.of(registerTargetLabel(p.connection()), withoutSecrets(String.join(SEPARATOR, targets(p)))));
        rows.add(DisplayRow.of(LABEL_ENVIRONMENT, environments.labelOf(p.environmentId())));
        switch (p.connection()) {
            case ArtemisConnection a -> artemisRows(rows, a, p.adopts());
            case KafkaConnection k -> kafkaRows(rows, k);
            case RabbitMqConnection r -> rabbitMqRows(rows, r);
            case ActiveMqConnection a -> activeMqRows(rows, a);
            case UnknownConnection _ -> {
                // An unknown system has no account or protocol rows to show.
            }
        }
        return rows;
    }

    private static void artemisRows(List<DisplayRow> rows, ArtemisConnection a, boolean adopts) {
        if (a.credentials() != null) {
            rows.add(DisplayRow.of(LABEL_MANAGEMENT_ACCOUNT, a.credentials().username()));
        }
        if (a.coreCredentials() != null) {
            rows.add(DisplayRow.of(LABEL_CORE_ACCOUNT, a.coreCredentials().username()));
        }
        rows.add(DisplayRow.of("Adopt the running configuration", adopts ? "yes" : "no"));
    }

    private static String extensions(Map<String, String> extensions) {
        return extensions == null || extensions.isEmpty()
                ? "none"
                : new TreeMap<>(extensions)
                        .entrySet().stream()
                                .map(e -> e.getKey() + "=" + e.getValue())
                                .collect(Collectors.joining(", "));
    }

    private static void kafkaRows(List<DisplayRow> rows, KafkaConnection k) {
        rows.add(DisplayRow.of("Security protocol", k.securityProtocol()));
        if (k.saslMechanism() != null) {
            rows.add(DisplayRow.of("SASL mechanism", k.saslMechanism()));
        }
        if (k.credentials() != null && k.credentials().username() != null) {
            rows.add(DisplayRow.of(LABEL_ACCOUNT, k.credentials().username()));
        }
        if (k.credentials() != null && k.credentials().oauth() != null) {
            KafkaOAuth oauth = k.credentials().oauth();
            rows.add(DisplayRow.of(LABEL_ACCOUNT, oauth.clientId()));
            rows.add(DisplayRow.of("OAuth token endpoint", withoutSecrets(oauth.tokenUrl())));
            if (oauth.scope() != null) {
                rows.add(DisplayRow.of("OAuth scope", oauth.scope()));
            }
            if (oauth.extensions() != null && !oauth.extensions().isEmpty()) {
                rows.add(DisplayRow.of(LABEL_EXTENSIONS, extensions(oauth.extensions())));
            }
        }
        registryRows(rows, k.registryKind(), k.registryUrl(), k.registryCredentials() != null);
        connectRows(rows, k.connectUrl(), k.connectCredentials() != null);
    }

    private static void rabbitMqRows(List<DisplayRow> rows, RabbitMqConnection r) {
        if (r.amqpEndpoints() != null && !r.amqpEndpoints().isEmpty()) {
            rows.add(DisplayRow.of("AMQP endpoints", String.join(SEPARATOR, r.amqpEndpoints())));
        }
        if (r.credentials() != null && r.credentials().username() != null) {
            rows.add(DisplayRow.of(LABEL_ACCOUNT, r.credentials().username()));
        }
    }

    private static void activeMqRows(List<DisplayRow> rows, ActiveMqConnection a) {
        rows.add(DisplayRow.of(
                "OpenWire URLs",
                withoutSecrets(
                        a.nodes().stream().map(ActiveMqNode::openwireUrl).collect(Collectors.joining(SEPARATOR)))));
        if (a.credentials() != null && a.credentials().username() != null) {
            rows.add(DisplayRow.of(LABEL_ACCOUNT, a.credentials().username()));
        }
    }

    private static String registerTargetLabel(Connection connection) {
        return switch (connection) {
            case KafkaConnection _ -> "Bootstrap servers";
            case RabbitMqConnection _ -> "Management URLs";
            case ActiveMqConnection _ -> "Jolokia URLs";
            default -> "Seed URLs";
        };
    }

    /** What the edit names, each beside what is stored now. */
    static List<DisplayRow> update(
            ClusterConnectionView stored,
            ClusterEnvironmentIndex clusters,
            EnvironmentService environments,
            ClusterService.ClusterUpdateParams p) {
        ClusterConnectionDetail now = stored.connection();
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of(LABEL_CLUSTER, clusters.labelOf(p.clusterId())));
        addIfSet(rows, "Name", stored.name(), p.name());
        addIfSet(rows, "Description", stored.description(), p.description());
        addAddresses(rows, "Seed URLs", now.seedUrls(), p.seedUrls());
        addIfSet(rows, "Management URL pattern", now.managementUrlPattern(), p.managementUrlPattern());
        addIfSet(rows, LABEL_TLS_BUNDLE, now.tlsBundle(), p.tlsBundle());
        if (p.connection() instanceof KafkaConnectionUpdate k) {
            kafkaUpdateRows(rows, now.kafka(), k);
        }
        if (p.connection() instanceof RabbitMqConnectionUpdate r) {
            rabbitMqUpdateRows(rows, now.rabbitmq(), r);
        }
        if (p.connection() instanceof ActiveMqConnectionUpdate a) {
            activeMqUpdateRows(rows, now.activemq(), a);
        }
        if (p.environmentId() != null) {
            rows.add(new DisplayRow(
                    LABEL_ENVIRONMENT,
                    environments.labelOf(clusters.environmentOf(p.clusterId())),
                    environments.labelOf(p.environmentId())));
        }
        account(rows, LABEL_MANAGEMENT_ACCOUNT, now.managementUsername(), p.management());
        if (p.clearCore()) {
            rows.add(new DisplayRow(LABEL_CORE_ACCOUNT, now.coreUsername(), "cleared"));
        } else {
            account(rows, LABEL_CORE_ACCOUNT, now.coreUsername(), p.core());
        }
        return rows;
    }

    /** An address before and after, without an account or secret that is written into it. */
    static DisplayRow address(String label, String before, String after) {
        String from = withoutSecrets(before);
        String to = withoutSecrets(after);
        boolean hidden = from != null && from.equals(to) && !before.equals(after);
        return new DisplayRow(label, from, hidden ? to + " (changed in a part that is not shown)" : to);
    }

    private static String withoutSecrets(String url) {
        if (url == null) {
            return null;
        }
        return PARAMETER
                .matcher(USER_INFO.matcher(url).replaceAll("//"))
                .replaceAll(parameter -> Matcher.quoteReplacement(
                        isSecret(parameter.group(1)) ? parameter.group(1) + SecretRedactor.MASK : parameter.group()));
    }

    private static boolean isSecret(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return SECRET_NAMES.stream().anyMatch(lower::contains);
    }

    private static void addAddresses(List<DisplayRow> rows, String label, List<String> before, List<String> after) {
        if (after != null) {
            rows.add(address(label, joined(before), joined(after)));
        }
    }

    private static void kafkaUpdateRows(List<DisplayRow> rows, KafkaConnectionDetail now, KafkaConnectionUpdate k) {
        addAddresses(rows, "Bootstrap servers", now.bootstrapServers(), k.bootstrapServers());
        addIfSet(rows, "Security protocol", now.securityProtocol(), k.securityProtocol());
        addIfSet(rows, "SASL mechanism", now.saslMechanism(), k.saslMechanism());
        addIfSet(rows, LABEL_TLS_BUNDLE, now.tlsBundle(), k.tlsBundle());
        addIfSet(rows, "Client id", now.clientId(), k.clientId());
        if (k.credentials() != null) {
            KafkaOAuth oauth = k.credentials().oauth();
            if (oauth == null) {
                addIfSet(rows, LABEL_ACCOUNT, now.username(), k.credentials().username());
            } else {
                addIfSet(rows, LABEL_ACCOUNT, now.username(), oauth.clientId());
                rows.add(address("OAuth token endpoint", now.oauthTokenUrl(), oauth.tokenUrl()));
                addIfSet(rows, "OAuth scope", now.oauthScope(), oauth.scope());
                if (!extensions(now.oauthExtensions()).equals(extensions(oauth.extensions()))) {
                    rows.add(new DisplayRow(
                            LABEL_EXTENSIONS, extensions(now.oauthExtensions()), extensions(oauth.extensions())));
                }
            }
            rows.add(DisplayRow.of(LABEL_ACCOUNT_SECRET, REDACTED_PASSWORD));
        }
        addIfSet(rows, "Schema registry", now.registryKind(), k.registryKind());
        if (k.registryUrl() != null) {
            rows.add(address("Schema registry URL", now.registryUrl(), k.registryUrl()));
        }
        if (k.registryCredentials() != null && !k.registryCredentials().isBlank()) {
            rows.add(DisplayRow.of("Schema registry credential", REDACTED_PASSWORD));
        }
        if (k.connectUrl() != null) {
            rows.add(address("Kafka Connect URL", now.connectUrl(), k.connectUrl()));
        }
        if (k.connectCredentials() != null && !k.connectCredentials().isBlank()) {
            rows.add(DisplayRow.of("Kafka Connect credential", REDACTED_PASSWORD));
        }
    }

    private static void connectRows(List<DisplayRow> rows, String url, boolean credential) {
        if (url != null && !url.isBlank()) {
            rows.add(DisplayRow.of("Kafka Connect URL", url));
            if (credential) {
                rows.add(DisplayRow.of("Kafka Connect credential", REDACTED_PASSWORD));
            }
        }
    }

    private static void registryRows(List<DisplayRow> rows, String kind, String url, boolean credential) {
        if (kind != null && !"none".equals(kind)) {
            rows.add(DisplayRow.of("Schema registry", kind));
            if (url != null) {
                rows.add(DisplayRow.of("Schema registry URL", url));
            }
            if (credential) {
                rows.add(DisplayRow.of("Schema registry credential", REDACTED_PASSWORD));
            }
        }
    }

    private static void activeMqUpdateRows(
            List<DisplayRow> rows, ActiveMqConnectionDetail now, ActiveMqConnectionUpdate a) {
        if (a.nodes() != null) {
            List<ActiveMqNodeDetail> nodes = now.nodes();
            rows.add(new DisplayRow(
                    "Nodes",
                    joined(nodes.stream().map(ActiveMqNodeDetail::name).toList()),
                    joined(a.nodes().stream().map(ActiveMqNode::name).toList())));
            addAddresses(
                    rows,
                    "Jolokia URLs",
                    nodes.stream().map(ActiveMqNodeDetail::jolokiaUrl).toList(),
                    a.nodes().stream().map(ActiveMqNode::jolokiaUrl).toList());
            addAddresses(
                    rows,
                    "OpenWire URLs",
                    nodes.stream().map(ActiveMqNodeDetail::openwireUrl).toList(),
                    a.nodes().stream().map(ActiveMqNode::openwireUrl).toList());
        }
        addIfSet(rows, LABEL_TLS_BUNDLE, now.tlsBundle(), a.tlsBundle());
        if (a.credentials() != null) {
            addIfSet(rows, LABEL_ACCOUNT, now.username(), a.credentials().username());
            rows.add(DisplayRow.of(LABEL_ACCOUNT_SECRET, REDACTED_PASSWORD));
        }
        addWatchInterval(rows, now.watchIntervalSeconds(), a.watchIntervalSeconds());
    }

    private static void rabbitMqUpdateRows(
            List<DisplayRow> rows, RabbitMqConnectionDetail now, RabbitMqConnectionUpdate r) {
        addAddresses(rows, "Management URLs", now.managementUrls(), r.managementUrls());
        addAddresses(rows, "AMQP endpoints", now.amqpEndpoints(), r.amqpEndpoints());
        addIfSet(rows, LABEL_TLS_BUNDLE, now.tlsBundle(), r.tlsBundle());
        if (r.credentials() != null) {
            addIfSet(rows, LABEL_ACCOUNT, now.username(), r.credentials().username());
            rows.add(DisplayRow.of(LABEL_ACCOUNT_SECRET, REDACTED_PASSWORD));
        }
        addIfSet(rows, "Virtual host of its events", now.eventVhost(), r.eventVhost());
        addWatchInterval(rows, now.watchIntervalSeconds(), r.watchIntervalSeconds());
    }

    private static void addWatchInterval(List<DisplayRow> rows, int before, Integer after) {
        if (after != null) {
            rows.add(new DisplayRow("Watch interval (seconds)", String.valueOf(before), String.valueOf(after)));
        }
    }

    private static String joined(List<String> values) {
        return values == null ? null : String.join(SEPARATOR, values);
    }

    private static void account(List<DisplayRow> rows, String label, String before, AccountUpdate account) {
        if (account == null) {
            return;
        }
        rows.add(new DisplayRow(label, before, account.username()));
        if (account.password() != null && !account.password().isEmpty()) {
            rows.add(DisplayRow.of(label + " password", REDACTED_PASSWORD));
        }
    }

    private static void addIfSet(List<DisplayRow> rows, String label, String before, String after) {
        if (after != null) {
            rows.add(new DisplayRow(label, before, after));
        }
    }
}
