package io.github.sudoitir.rahdar.platform.clusters.web;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.platform.clusters.ManagementUrlPattern;
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** The write side of the cluster API. */
public final class ClusterRequests {

    private static final String PASSWORD_FIELD = ", password=";

    private ClusterRequests() {}

    /**
     * {@code POST /clusters}: the system the cluster runs, its name, and a {@code connection} shaped by that
     * system (ADR-0219). A system Rahdar does not load, or a connection for another system, is refused as an
     * unsupported system.
     *
     * @param system the broker system's id, such as {@code kafka}
     * @param name optional display name; defaults to the first seed's or bootstrap server's host
     * @param environmentId optional environment to place the cluster in
     * @param adopt whether to save what the cluster's live nodes run as its revision 1 (ADR-0176); Artemis only
     * @param connection how to reach the cluster
     */
    public record RegisterClusterRequest(
            @NotBlank String system,
            String name,
            String description,
            UUID environmentId,
            Boolean adopt,
            @NotNull @Valid Connection connection) {

        public record Credentials(
                @NotBlank String username, @NotBlank String password) {

            /** The password is never printed. */
            @Override
            public String toString() {
                return "Credentials[username=" + username + PASSWORD_FIELD + SecretRedactor.MASK + "]";
            }
        }

        @JsonIgnore
        @Schema(hidden = true)
        public boolean adopts() {
            return Boolean.TRUE.equals(adopt);
        }

        /** The Artemis connection; what the Jolokia registration reads. */
        @JsonIgnore
        @Schema(hidden = true)
        public ArtemisConnection artemis() {
            return (ArtemisConnection) connection;
        }

        @JsonIgnore
        @Schema(hidden = true)
        public List<String> seedUrls() {
            return artemis().seedUrls();
        }

        @JsonIgnore
        @Schema(hidden = true)
        public Credentials credentials() {
            return artemis().credentials();
        }

        @JsonIgnore
        @Schema(hidden = true)
        public Credentials coreCredentials() {
            return artemis().coreCredentials();
        }

        @JsonIgnore
        @Schema(hidden = true)
        public String tlsBundle() {
            return connection.tlsBundle();
        }

        @JsonIgnore
        @Schema(hidden = true)
        public String managementUrlPattern() {
            return artemis().managementUrlPattern();
        }

        @JsonIgnore
        @Schema(hidden = true)
        public boolean hasCredentials() {
            return credentials() != null;
        }

        @JsonIgnore
        @Schema(hidden = true)
        public boolean hasCoreCredentials() {
            return coreCredentials() != null;
        }

        /** How a cluster is reached: a sealed union keyed by the cluster's system. */
        @JsonTypeInfo(
                use = JsonTypeInfo.Id.NAME,
                include = JsonTypeInfo.As.EXISTING_PROPERTY,
                property = "system",
                visible = true,
                defaultImpl = UnknownConnection.class)
        @JsonSubTypes({
            @JsonSubTypes.Type(value = ArtemisConnection.class, name = "artemis"),
            @JsonSubTypes.Type(value = KafkaConnection.class, name = "kafka"),
            @JsonSubTypes.Type(value = RabbitMqConnection.class, name = "rabbitmq"),
            @JsonSubTypes.Type(value = ActiveMqConnection.class, name = "activemq")
        })
        @Schema(
                discriminatorProperty = "system",
                discriminatorMapping = {
                    @DiscriminatorMapping(value = "artemis", schema = ArtemisConnection.class),
                    @DiscriminatorMapping(value = "kafka", schema = KafkaConnection.class),
                    @DiscriminatorMapping(value = "rabbitmq", schema = RabbitMqConnection.class),
                    @DiscriminatorMapping(value = "activemq", schema = ActiveMqConnection.class)
                },
                oneOf = {
                    ArtemisConnection.class,
                    KafkaConnection.class,
                    RabbitMqConnection.class,
                    ActiveMqConnection.class
                })
        public sealed interface Connection
                permits ArtemisConnection, KafkaConnection, RabbitMqConnection, ActiveMqConnection, UnknownConnection {

            String system();

            /** The Spring SSL bundle the cluster is reached with, or {@code null}. */
            String tlsBundle();
        }

        /** A connection for a system no installed driver serves; refused before anything else is read. */
        public record UnknownConnection(String system) implements Connection {

            @Override
            public String tlsBundle() {
                return null;
            }
        }

        /**
         * An Artemis cluster is registered from a <em>list</em> of seed URLs (ADR-0013): paste the management
         * addresses you can actually reach, and discovery matches them to broker NodeIDs. One seed is enough: the
         * rest of the cluster's nodes get a management URL derived from {@code managementUrlPattern} and proved by
         * NodeID (ADR-0175).
         *
         * @param seedUrls full Jolokia base URLs, e.g. {@code http://broker-1:8161/console/jolokia}
         * @param credentials optional HTTP Basic credentials, shared by every node
         * @param coreCredentials optional Core-protocol credentials; when omitted, the Core client reuses
         *     {@code credentials} (ADR-0026)
         * @param tlsBundle optional Spring SSL bundle name for HTTPS brokers
         * @param managementUrlPattern optional {@code scheme://{host}:port/path}; defaults to the first seed with
         *     its host replaced by {@code {host}}
         */
        public record ArtemisConnection(
                @NotBlank @Schema(allowableValues = "artemis")
                String system,

                @NotEmpty List<@NotBlank String> seedUrls,
                @Valid Credentials credentials,
                @Valid Credentials coreCredentials,
                String tlsBundle,
                String managementUrlPattern)
                implements Connection {

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Put the account in the Management account fields, not in the URL.") public boolean isSeedsWithoutAccount() {
                return seedUrls == null || seedUrls.stream().noneMatch(AddressSecrets::hasAccount);
            }

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(
                    message =
                            "managementUrlPattern must be http(s)://{host}[:port][/path], with {host} as the whole host")
            public boolean isPatternValid() {
                return managementUrlPattern == null
                        || managementUrlPattern.isBlank()
                        || ManagementUrlPattern.isValid(managementUrlPattern);
            }
        }

        /**
         * A Kafka cluster is reached at its bootstrap servers (ADR-0219).
         *
         * @param bootstrapServers {@code host:port} entries, the port defaulting to 9092; never a scheme or an account
         * @param securityProtocol PLAINTEXT, SSL, SASL_PLAINTEXT or SASL_SSL
         * @param saslMechanism PLAIN, SCRAM-SHA-256, SCRAM-SHA-512 or OAUTHBEARER, exactly when the protocol is SASL
         * @param credentials a user name and password for PLAIN and SCRAM, a token or an OAuth client for OAUTHBEARER
         * @param tlsBundle optional Spring SSL bundle: the trust store and a client certificate
         * @param clientId optional client id the brokers see in their logs
         * @param registryKind {@code none} or {@code confluent}; omitted means none
         * @param registryUrl a Confluent-compatible registry's base URL
         * @param registryCredentials the registry credential as {@code user:password}; never returned
         * @param connectUrl the base URL of the cluster's Kafka Connect REST API; omitted means none
         * @param connectCredentials the Connect credential as {@code user:password}; never returned
         */
        public record KafkaConnection(
                @NotBlank @Schema(allowableValues = "kafka") String system,
                @NotEmpty List<@NotBlank String> bootstrapServers,
                @NotBlank String securityProtocol,
                String saslMechanism,
                @Valid KafkaCredentials credentials,
                String tlsBundle,
                String clientId,

                @Schema(allowableValues = {"none", "confluent"})
                String registryKind,

                String registryUrl,

                @Schema(description = "user:password. Never returned.")
                String registryCredentials,

                @Schema(nullable = true) String connectUrl,

                @Schema(description = "user:password. Never returned.")
                String connectCredentials)
                implements Connection {

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Put the account in the credentials, not in a URL.") public boolean isWithoutAccountInUrl() {
                return RabbitMqLimits.noUserInfo(bootstrapServers)
                        && !AddressSecrets.hasAccount(registryUrl)
                        && !AddressSecrets.hasAccount(connectUrl)
                        && (credentials == null
                                || credentials.oauth() == null
                                || !AddressSecrets.hasAccount(
                                        credentials.oauth().tokenUrl()));
            }

            /** A registration that names no Kafka Connect cluster. */
            public KafkaConnection(
                    String system,
                    List<String> bootstrapServers,
                    String securityProtocol,
                    String saslMechanism,
                    KafkaCredentials credentials,
                    String tlsBundle,
                    String clientId,
                    String registryKind,
                    String registryUrl,
                    String registryCredentials) {
                this(
                        system,
                        bootstrapServers,
                        securityProtocol,
                        saslMechanism,
                        credentials,
                        tlsBundle,
                        clientId,
                        registryKind,
                        registryUrl,
                        registryCredentials,
                        null,
                        null);
            }

            /** A registration that names no schema registry. */
            public KafkaConnection(
                    String system,
                    List<String> bootstrapServers,
                    String securityProtocol,
                    String saslMechanism,
                    KafkaCredentials credentials,
                    String tlsBundle,
                    String clientId) {
                this(
                        system,
                        bootstrapServers,
                        securityProtocol,
                        saslMechanism,
                        credentials,
                        tlsBundle,
                        clientId,
                        null,
                        null,
                        null,
                        null,
                        null);
            }

            public KafkaConnection {
                if (registryKind == null || registryKind.isBlank()) {
                    registryKind = "none";
                }
            }

            /** The registry credential is never printed. */
            @Override
            public String toString() {
                return "KafkaConnection[system=" + system + ", bootstrapServers=" + bootstrapServers
                        + ", securityProtocol=" + securityProtocol + ", saslMechanism=" + saslMechanism
                        + ", credentials=" + credentials + ", tlsBundle=" + tlsBundle + ", clientId=" + clientId
                        + ", registryKind=" + registryKind + ", registryUrl=" + registryUrl + ", registryCredentials="
                        + (registryCredentials == null ? "none" : SecretRedactor.MASK) + ", connectUrl=" + connectUrl
                        + ", connectCredentials=" + (connectCredentials == null ? "none" : SecretRedactor.MASK) + "]";
            }
        }

        /**
         * A RabbitMQ cluster is reached at its management API and, for browsing, sending and receiving, its AMQP
         * listeners (ADR-0222). One account serves both planes.
         *
         * @param managementUrls {@code http(s)://host:port[/prefix]}, tried in order; no account in the URL
         * @param amqpEndpoints {@code amqp(s)://host:port}; none registers the cluster for management only
         * @param credentials a user name and password, or a token
         * @param tlsBundle optional Spring SSL bundle: the trust store and a client certificate
         * @param eventVhost the virtual host whose event exchange is watched; {@code /} when left out
         * @param watchIntervalSeconds how often the cluster is read, at least 1; 10 when left out
         */
        public record RabbitMqConnection(
                @NotBlank @Schema(allowableValues = "rabbitmq")
                String system,

                @NotEmpty @Size(max = RabbitMqLimits.MAX_MANAGEMENT_URLS) List<@NotBlank String> managementUrls,

                @Size(max = RabbitMqLimits.MAX_AMQP_ENDPOINTS) List<@NotBlank String> amqpEndpoints,

                @Valid RabbitMqCredentials credentials,
                String tlsBundle,
                String eventVhost,
                @Min(1) Integer watchIntervalSeconds)
                implements Connection {

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Put the account in the credentials, not in a URL.") public boolean isWithoutAccountInUrl() {
                return RabbitMqLimits.noUserInfo(managementUrls) && RabbitMqLimits.noUserInfo(amqpEndpoints);
            }

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Management URLs are http or https; AMQP endpoints are amqp or amqps.") public boolean isSchemesValid() {
                return RabbitMqLimits.schemesIn(managementUrls, "http", "https")
                        && RabbitMqLimits.schemesIn(amqpEndpoints, "amqp", "amqps");
            }
        }

        /**
         * An ActiveMQ Classic broker or shared-store pair: the declared nodes, each with an OpenWire URL for messages
         * and a Jolokia URL for management. Every node is asked who is live, so every node needs a Jolokia URL.
         *
         * @param nodes one broker or the nodes of one shared store, at most {@value ActiveMqLimits#MAX_NODES}
         * @param credentials one account for both planes
         * @param tlsBundle optional Spring SSL bundle: the trust store and a client certificate
         * @param watchIntervalSeconds how often the cluster is read, at least 1; 10 when left out
         */
        public record ActiveMqConnection(
                @NotBlank @Schema(allowableValues = "activemq")
                String system,

                @NotEmpty @Size(max = ActiveMqLimits.MAX_NODES) List<@Valid @NotNull ActiveMqNode> nodes,

                @Valid ActiveMqCredentials credentials,
                String tlsBundle,
                @Min(1) Integer watchIntervalSeconds)
                implements Connection {

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Put the account in the credentials, not in a URL.") public boolean isWithoutAccountInUrl() {
                return ActiveMqLimits.noUserInfo(nodes);
            }

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "OpenWire URLs are tcp or ssl; Jolokia URLs are http or https.") public boolean isSchemesValid() {
                return ActiveMqLimits.schemesValid(nodes);
            }

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Every node needs a name, and no two nodes share one.") public boolean isNamesUnique() {
                return ActiveMqLimits.namesUnique(nodes);
            }
        }
    }

    /** One declared ActiveMQ Classic node. */
    public record ActiveMqNode(
            @NotBlank String name,

            @NotBlank @Schema(description = "tcp://host:port or ssl://host:port")
            String openwireUrl,

            @NotBlank @Schema(description = "http(s)://host:port/api/jolokia; every node is asked who is live.")
            String jolokiaUrl,

            @Schema(
                    nullable = true,
                    description = "Nodes with the same non-blank value share one message store (a shared-store"
                            + " pair); absent, null or blank means the node has its own store. A label of up to"
                            + " 255 characters with no control characters; the console uses the name of the group's"
                            + " first node.")
            String storeGroup) {}

    /** Limits and checks the ActiveMQ Classic connection shares with the module that reaches the cluster. */
    static final class ActiveMqLimits {

        static final int MAX_NODES = 8;

        private ActiveMqLimits() {}

        static boolean noUserInfo(List<ActiveMqNode> nodes) {
            return nodes == null
                    || nodes.stream()
                            .filter(n -> n != null)
                            .allMatch(n -> RabbitMqLimits.noUserInfo(Arrays.asList(n.openwireUrl(), n.jolokiaUrl())));
        }

        static boolean schemesValid(List<ActiveMqNode> nodes) {
            return nodes == null
                    || nodes.stream()
                            .filter(n -> n != null)
                            .allMatch(n -> RabbitMqLimits.schemesIn(Arrays.asList(n.openwireUrl()), "tcp", "ssl")
                                    && RabbitMqLimits.schemesIn(Arrays.asList(n.jolokiaUrl()), "http", "https"));
        }

        static boolean namesUnique(List<ActiveMqNode> nodes) {
            if (nodes == null) {
                return true;
            }
            List<String> names = nodes.stream()
                    .filter(n -> n != null)
                    .map(n -> n.name() == null ? "" : n.name().strip().toLowerCase(Locale.ROOT))
                    .toList();
            return names.stream().noneMatch(String::isEmpty)
                    && names.stream().distinct().count() == names.size();
        }
    }

    /** An ActiveMQ Classic account: a user name and password. Never returned. */
    public record ActiveMqCredentials(String username, String password) {

        /** The password is never printed; whether it is set is. */
        @Override
        public String toString() {
            return "ActiveMqCredentials[username=" + username + PASSWORD_FIELD
                    + (password == null ? "none" : SecretRedactor.MASK) + "]";
        }
    }

    /** Limits and checks the RabbitMQ connection shares with the module that reaches the cluster. */
    static final class RabbitMqLimits {

        static final int MAX_MANAGEMENT_URLS = 16;
        static final int MAX_AMQP_ENDPOINTS = 32;

        private RabbitMqLimits() {}

        static boolean noUserInfo(List<String> addresses) {
            return addresses == null || addresses.stream().noneMatch(AddressSecrets::hasAccount);
        }

        static boolean schemesIn(List<String> addresses, String... schemes) {
            if (addresses == null) {
                return true;
            }
            List<String> allowed = List.of(schemes);
            return addresses.stream().allMatch(a -> {
                int at = a == null ? -1 : a.indexOf("://");
                return at > 0 && allowed.contains(a.substring(0, at).toLowerCase(Locale.ROOT));
            });
        }
    }

    /** A RabbitMQ account: a user name and password, or a bearer token. Never returned. */
    public record RabbitMqCredentials(String username, String password, String token) {

        /** The password and the token are never printed; whether each is set is. */
        @Override
        public String toString() {
            return "RabbitMqCredentials[username=" + username + PASSWORD_FIELD
                    + (password == null ? "none" : SecretRedactor.MASK) + ", token="
                    + (token == null ? "none" : SecretRedactor.MASK) + "]";
        }
    }

    /** A Kafka account: a user name and password, a bearer token, or an OAuth client. Never returned. */
    public record KafkaCredentials(
            String username,
            String password,
            String token,
            @Schema(nullable = true) @Valid KafkaOAuth oauth) {

        /** An account that is not an OAuth client. */
        public KafkaCredentials(String username, String password, String token) {
            this(username, password, token, null);
        }

        /** The password and the token are never printed; whether each is set is. */
        @Override
        public String toString() {
            return "KafkaCredentials[username=" + username + PASSWORD_FIELD
                    + (password == null ? "none" : SecretRedactor.MASK) + ", token="
                    + (token == null ? "none" : SecretRedactor.MASK) + ", oauth=" + oauth + "]";
        }
    }

    /**
     * An OAuth 2.0 client that signs in at a token endpoint with the client credentials grant. Rahdar gets a new
     * token before the one in use ends.
     */
    public record KafkaOAuth(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "The token endpoint, http or https.")
            String tokenUrl,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String clientId,

            @Schema(
                    nullable = true,
                    description =
                            "Required to register. In an edit, empty or omitted keeps the stored one unless where the account signs in, or the brokers, changed. Never returned.")
            String clientSecret,

            @Schema(nullable = true, description = "Omitted lets the endpoint decide.")
            String scope,

            @Schema(
                    nullable = true,
                    description =
                            "SASL extensions the brokers are sent beside the token, by name, such as the logical cluster of a hosted service. Not secret.")
            Map<String, String> extensions) {

        /** A client whose brokers need nothing beside the token. */
        public KafkaOAuth(String tokenUrl, String clientId, String clientSecret, String scope) {
            this(tokenUrl, clientId, clientSecret, scope, null);
        }

        @Override
        public String toString() {
            return "KafkaOAuth[tokenUrl=" + tokenUrl + ", clientId=" + clientId + ", clientSecret="
                    + (clientSecret == null ? "none" : SecretRedactor.MASK) + ", scope=" + scope
                    + ", extensions=" + extensions + "]";
        }
    }

    /**
     * One account in {@link UpdateClusterRequest}: the password is optional, because an empty one keeps the
     * stored one.
     */
    public record AccountUpdate(String username, String password) {

        /** What a JSON {@code null} for the Core account reads as: clear it, so Core uses the management account. */
        public static final AccountUpdate CLEAR = new AccountUpdate(null, null);

        /** The password is never printed. */
        @Override
        public String toString() {
            return "AccountUpdate[username=" + username + PASSWORD_FIELD
                    + (password == null ? "none" : SecretRedactor.MASK) + "]";
        }

        boolean named() {
            return username != null && !username.isBlank();
        }
    }

    /** Tells a Core account that is {@code null} in the request from one that is left out: that one is {@code null} in Java. */
    static final class CoreAccountDeserializer extends ValueDeserializer<AccountUpdate> {

        @Override
        public AccountUpdate deserialize(JsonParser parser, DeserializationContext context) {
            return context.readValue(parser, AccountUpdate.class);
        }

        @Override
        public AccountUpdate getNullValue(DeserializationContext context) {
            return AccountUpdate.CLEAR;
        }

        @Override
        public Object getAbsentValue(DeserializationContext context) {
            return null;
        }
    }

    /**
     * {@code PATCH /clusters/{id}}: change the cluster's name, description and environment, and its
     * {@code connection}, shaped by its system. A field left out is left as it is, and a secret left out keeps the
     * stored one. {@code ?dryRun=true} checks the edited connection and saves nothing. Typed confirmation of a
     * credential change is enforced in the UI.
     *
     * @param connection the new connection; its {@code system} must be the cluster's
     */
    public record UpdateClusterRequest(
            String name,
            String description,
            UUID environmentId,
            @Valid ConnectionUpdate connection) {

        /** An edit of how a cluster is reached: a sealed union keyed by the cluster's system. */
        @JsonTypeInfo(
                use = JsonTypeInfo.Id.NAME,
                include = JsonTypeInfo.As.EXISTING_PROPERTY,
                property = "system",
                visible = true,
                defaultImpl = UnknownConnectionUpdate.class)
        @JsonSubTypes({
            @JsonSubTypes.Type(value = ArtemisConnectionUpdate.class, name = "artemis"),
            @JsonSubTypes.Type(value = KafkaConnectionUpdate.class, name = "kafka"),
            @JsonSubTypes.Type(value = RabbitMqConnectionUpdate.class, name = "rabbitmq"),
            @JsonSubTypes.Type(value = ActiveMqConnectionUpdate.class, name = "activemq")
        })
        @Schema(
                discriminatorProperty = "system",
                discriminatorMapping = {
                    @DiscriminatorMapping(value = "artemis", schema = ArtemisConnectionUpdate.class),
                    @DiscriminatorMapping(value = "kafka", schema = KafkaConnectionUpdate.class),
                    @DiscriminatorMapping(value = "rabbitmq", schema = RabbitMqConnectionUpdate.class),
                    @DiscriminatorMapping(value = "activemq", schema = ActiveMqConnectionUpdate.class)
                },
                oneOf = {
                    ArtemisConnectionUpdate.class,
                    KafkaConnectionUpdate.class,
                    RabbitMqConnectionUpdate.class,
                    ActiveMqConnectionUpdate.class
                })
        public sealed interface ConnectionUpdate
                permits ArtemisConnectionUpdate,
                        KafkaConnectionUpdate,
                        RabbitMqConnectionUpdate,
                        ActiveMqConnectionUpdate,
                        UnknownConnectionUpdate {

            String system();
        }

        /** An edit for a system no installed driver serves. */
        public record UnknownConnectionUpdate(String system) implements ConnectionUpdate {}

        /**
         * An Artemis cluster's edit. {@code core} set to {@code null} clears the Core account, so Core connections use
         * the management account again.
         *
         * @param seedUrls the management URLs the operator gives as seeds; a seed no longer listed stops being one
         * @param tlsBundle a Spring SSL bundle name; empty clears it
         */
        public record ArtemisConnectionUpdate(
                @Schema(allowableValues = "artemis") String system,
                List<@NotBlank String> seedUrls,
                String managementUrlPattern,
                String tlsBundle,
                AccountUpdate management,

                @JsonDeserialize(using = CoreAccountDeserializer.class)
                @Schema(
                        nullable = true,
                        description =
                                "Null clears the Core account, so Core uses the management account. Leave the field out to keep it.")
                AccountUpdate core)
                implements ConnectionUpdate {

            /** The wire name of this connection's system. */
            public static final String WIRE = "artemis";

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "an account needs a username") public boolean isAccountNamed() {
                return (management == null || management.named())
                        && (core == null || core == AccountUpdate.CLEAR || core.named());
            }

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(
                    message =
                            "managementUrlPattern must be http(s)://{host}[:port][/path], with {host} as the whole host")
            public boolean isPatternValid() {
                return managementUrlPattern == null || ManagementUrlPattern.isValid(managementUrlPattern);
            }

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Put the account in the Management account fields, not in the URL.") public boolean isSeedsWithoutAccount() {
                return seedUrls == null || seedUrls.stream().noneMatch(AddressSecrets::hasAccount);
            }
        }

        /**
         * A Kafka cluster's edit: a field left out is left as it is, and a secret left out keeps the stored one,
         * unless the bootstrap servers, the protocol, the mechanism or the user name changed, which need it again so
         * a stored secret never reaches a server the cluster did not already use.
         */
        public record KafkaConnectionUpdate(
                @Schema(allowableValues = "kafka") String system,
                List<@NotBlank String> bootstrapServers,
                String securityProtocol,
                String saslMechanism,
                @Valid KafkaCredentials credentials,
                String tlsBundle,
                String clientId,

                @Schema(
                        nullable = true,
                        allowableValues = {"none", "confluent"},
                        description = "Omitted leaves the stored registry. none clears it.")
                String registryKind,

                @Schema(nullable = true) String registryUrl,

                @Schema(
                        nullable = true,
                        description =
                                "user:password. Empty or omitted keeps the stored credential unless the registry changed. Never returned.")
                String registryCredentials,

                @Schema(
                        nullable = true,
                        description = "Omitted leaves the stored Connect URL. An empty string clears it.")
                String connectUrl,

                @Schema(
                        nullable = true,
                        description =
                                "user:password. Empty or omitted keeps the stored credential unless the Connect URL changed. Never returned.")
                String connectCredentials)
                implements ConnectionUpdate {

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Put the account in the credentials, not in a URL.") public boolean isWithoutAccountInUrl() {
                return RabbitMqLimits.noUserInfo(bootstrapServers)
                        && !AddressSecrets.hasAccount(registryUrl)
                        && !AddressSecrets.hasAccount(connectUrl)
                        && (credentials == null
                                || credentials.oauth() == null
                                || !AddressSecrets.hasAccount(
                                        credentials.oauth().tokenUrl()));
            }

            /** An edit that does not touch Kafka Connect. */
            public KafkaConnectionUpdate(
                    String system,
                    List<String> bootstrapServers,
                    String securityProtocol,
                    String saslMechanism,
                    KafkaCredentials credentials,
                    String tlsBundle,
                    String clientId,
                    String registryKind,
                    String registryUrl,
                    String registryCredentials) {
                this(
                        system,
                        bootstrapServers,
                        securityProtocol,
                        saslMechanism,
                        credentials,
                        tlsBundle,
                        clientId,
                        registryKind,
                        registryUrl,
                        registryCredentials,
                        null,
                        null);
            }

            /** An edit that does not touch the schema registry. */
            public KafkaConnectionUpdate(
                    String system,
                    List<String> bootstrapServers,
                    String securityProtocol,
                    String saslMechanism,
                    KafkaCredentials credentials,
                    String tlsBundle,
                    String clientId) {
                this(
                        system,
                        bootstrapServers,
                        securityProtocol,
                        saslMechanism,
                        credentials,
                        tlsBundle,
                        clientId,
                        null,
                        null,
                        null,
                        null,
                        null);
            }

            /** The registry credential is never printed. */
            @Override
            public String toString() {
                return "KafkaConnectionUpdate[system=" + system + ", bootstrapServers=" + bootstrapServers
                        + ", securityProtocol=" + securityProtocol + ", saslMechanism=" + saslMechanism
                        + ", credentials=" + credentials + ", tlsBundle=" + tlsBundle + ", clientId=" + clientId
                        + ", registryKind=" + registryKind + ", registryUrl=" + registryUrl + ", registryCredentials="
                        + (registryCredentials == null || registryCredentials.isBlank() ? "none" : SecretRedactor.MASK)
                        + ", connectUrl=" + connectUrl + ", connectCredentials="
                        + (connectCredentials == null || connectCredentials.isBlank() ? "none" : SecretRedactor.MASK)
                        + "]";
            }
        }

        /**
         * A RabbitMQ cluster's edit: a field left out is left as it is, and a secret left out keeps the stored one,
         * unless the management URLs, the AMQP endpoints or the user name changed, which need it again so a stored
         * secret never reaches a server the cluster did not already use.
         */
        public record RabbitMqConnectionUpdate(
                @Schema(allowableValues = "rabbitmq") String system,

                @Size(max = RabbitMqLimits.MAX_MANAGEMENT_URLS) List<@NotBlank String> managementUrls,

                @Size(max = RabbitMqLimits.MAX_AMQP_ENDPOINTS) List<@NotBlank String> amqpEndpoints,

                @Valid RabbitMqCredentials credentials,
                String tlsBundle,
                String eventVhost,
                @Min(1) Integer watchIntervalSeconds)
                implements ConnectionUpdate {

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Put the account in the credentials, not in a URL.") public boolean isWithoutAccountInUrl() {
                return RabbitMqLimits.noUserInfo(managementUrls) && RabbitMqLimits.noUserInfo(amqpEndpoints);
            }

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Management URLs are http or https; AMQP endpoints are amqp or amqps.") public boolean isSchemesValid() {
                return RabbitMqLimits.schemesIn(managementUrls, "http", "https")
                        && RabbitMqLimits.schemesIn(amqpEndpoints, "amqp", "amqps");
            }
        }

        /**
         * An ActiveMQ Classic cluster's edit: a field left out is left as it is, and a password left out keeps the
         * stored one, unless the nodes or the user name changed, which need it again so a stored secret never reaches
         * a server the cluster did not already use.
         */
        public record ActiveMqConnectionUpdate(
                @Schema(allowableValues = "activemq") String system,

                @Size(max = ActiveMqLimits.MAX_NODES) List<@Valid @NotNull ActiveMqNode> nodes,

                @Valid ActiveMqCredentials credentials,
                String tlsBundle,
                @Min(1) Integer watchIntervalSeconds)
                implements ConnectionUpdate {

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Put the account in the credentials, not in a URL.") public boolean isWithoutAccountInUrl() {
                return ActiveMqLimits.noUserInfo(nodes);
            }

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "OpenWire URLs are tcp or ssl; Jolokia URLs are http or https.") public boolean isSchemesValid() {
                return ActiveMqLimits.schemesValid(nodes);
            }

            @JsonIgnore
            @Schema(hidden = true)
            @AssertTrue(message = "Every node needs a name, and no two nodes share one.") public boolean isNamesUnique() {
                return ActiveMqLimits.namesUnique(nodes);
            }
        }

        @JsonIgnore
        @Schema(hidden = true)
        public ArtemisConnectionUpdate artemis() {
            return connection instanceof ArtemisConnectionUpdate a ? a : null;
        }

        @JsonIgnore
        @Schema(hidden = true)
        public List<String> seedUrls() {
            return artemis() == null ? null : artemis().seedUrls();
        }

        @JsonIgnore
        @Schema(hidden = true)
        public String managementUrlPattern() {
            return artemis() == null ? null : artemis().managementUrlPattern();
        }

        @JsonIgnore
        @Schema(hidden = true)
        public String tlsBundle() {
            return artemis() == null ? null : artemis().tlsBundle();
        }

        @JsonIgnore
        @Schema(hidden = true)
        public AccountUpdate management() {
            return artemis() == null ? null : artemis().management();
        }

        @JsonIgnore
        @Schema(hidden = true)
        public AccountUpdate core() {
            return artemis() == null ? null : artemis().core();
        }

        @JsonIgnore
        @Schema(hidden = true)
        @AssertTrue(message = "name must not be blank") public boolean isNameValid() {
            return name == null || !name.isBlank();
        }
    }

    /**
     * {@code PATCH /clusters/{id}/nodes/{nodeId}} — give a discovered node a
     * reachable management URL, a reachable Core URL, or both. At least one is
     * required (ADR-0026); a manual value is never overwritten by discovery.
     */
    public record NodeOverrideRequest(String jolokiaUrl, String coreUrl) {

        @JsonIgnore
        @Schema(hidden = true)
        @AssertTrue(message = "at least one of jolokiaUrl or coreUrl is required") public boolean isAtLeastOneUrlPresent() {
            return isPresent(jolokiaUrl) || isPresent(coreUrl);
        }

        @JsonIgnore
        @Schema(hidden = true)
        @AssertTrue(message = "Put the account in the cluster's connection, not in a URL.") public boolean isWithoutAccountInUrl() {
            return !AddressSecrets.hasAccount(jolokiaUrl) && !AddressSecrets.hasAccount(coreUrl);
        }

        @JsonIgnore
        @Schema(hidden = true)
        public boolean hasJolokiaUrl() {
            return isPresent(jolokiaUrl);
        }

        @JsonIgnore
        @Schema(hidden = true)
        public boolean hasCoreUrl() {
            return isPresent(coreUrl);
        }

        private static boolean isPresent(String value) {
            return value != null && !value.isBlank();
        }
    }
}
