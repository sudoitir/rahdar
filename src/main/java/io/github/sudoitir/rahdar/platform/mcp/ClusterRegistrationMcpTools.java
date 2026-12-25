package io.github.sudoitir.rahdar.platform.mcp;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import io.github.sudoitir.rahdar.kernel.core.RahdarProperties;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The {@code prepare_cluster} MCP tool: a link to the registration form with everything filled in but the secrets. The
 * person types those, checks the connection and registers, so a broker password never passes through a model, and an
 * agent never makes this server open a connection. Nothing is stored or contacted here.
 */
@Component
@RequiredArgsConstructor
public class ClusterRegistrationMcpTools {

    static final String TOOL = "prepare_cluster";

    /** The body shape of each system, for the catalogue. A trailing {@code ?} marks what may be left out. */
    static final String SHAPE =
            "kafka {bootstrapServers:[host:port], securityProtocol:PLAINTEXT|SSL|SASL_PLAINTEXT|SASL_SSL, "
                    + "saslMechanism?:PLAIN|SCRAM-SHA-256|SCRAM-SHA-512|OAUTHBEARER, "
                    + "credentials?:{username} or {oauth:{tokenUrl,clientId,scope?}}, clientId?, "
                    + "registryKind?:none|confluent, registryUrl?, connectUrl?}; "
                    + "rabbitmq {managementUrls:[http(s)://host:15672], amqpEndpoints?:[amqp(s)://host:5672], "
                    + "credentials?:{username}, eventVhost?}; "
                    + "activemq {nodes:[{name, openwireUrl:tcp|ssl://host:61616, jolokiaUrl:http(s)://host:8161/api/jolokia, "
                    + "storeGroup?}], credentials?:{username}}; "
                    + "artemis {seedUrls:[http(s)://host:8161/console/jolokia], credentials?:{username}, "
                    + "coreCredentials?:{username}, managementUrlPattern?}";

    /** A link longer than this may be cut or refused by a proxy on the way. */
    private static final int MAX_CONNECTION = 4_000;

    private static final Set<String> SECRETS =
            Set.of("password", "token", "clientSecret", "registryCredentials", "connectCredentials", "secret");

    private static final String CREDENTIALS = "credentials";
    private static final Set<String> USERNAME = Set.of("username");

    /** The fields of each object a connection may hold, by system and then by the object's own name. */
    private static final Map<String, Map<String, Set<String>>> FIELDS = Map.of(
            "kafka",
            Map.of(
                    "",
                    Set.of(
                            "bootstrapServers",
                            "securityProtocol",
                            "saslMechanism",
                            CREDENTIALS,
                            "clientId",
                            "registryKind",
                            "registryUrl",
                            "connectUrl"),
                    CREDENTIALS,
                    Set.of("username", "oauth"),
                    "oauth",
                    Set.of("tokenUrl", "clientId", "scope")),
            "rabbitmq",
            Map.of("", Set.of("managementUrls", "amqpEndpoints", CREDENTIALS, "eventVhost"), CREDENTIALS, USERNAME),
            "activemq",
            Map.of(
                    "",
                    Set.of("nodes", CREDENTIALS),
                    CREDENTIALS,
                    USERNAME,
                    "nodes",
                    Set.of("name", "openwireUrl", "jolokiaUrl", "storeGroup")),
            "artemis",
            Map.of(
                    "",
                    Set.of("seedUrls", CREDENTIALS, "coreCredentials", "managementUrlPattern"),
                    CREDENTIALS,
                    USERNAME,
                    "coreCredentials",
                    USERNAME));

    /** The list of addresses each system cannot do without. */
    private static final Map<String, String> ADDRESSES = Map.of(
            "kafka", "bootstrapServers",
            "rabbitmq", "managementUrls",
            "activemq", "nodes",
            "artemis", "seedUrls");

    private static final Set<String> OBJECTS = Set.of(CREDENTIALS, "coreCredentials", "oauth");
    private static final Set<String> LISTS =
            Set.of("bootstrapServers", "managementUrls", "amqpEndpoints", "seedUrls", "nodes");
    private static final Set<String> ADDRESS_FIELDS = Set.of(
            "bootstrapServers",
            "registryUrl",
            "connectUrl",
            "tokenUrl",
            "managementUrls",
            "amqpEndpoints",
            "openwireUrl",
            "jolokiaUrl",
            "seedUrls",
            "managementUrlPattern");

    /** What the form takes as one address: a space or a comma would make it two, and other letters can look alike. */
    private static final Pattern ONE_ADDRESS = Pattern.compile("[\\x21-\\x7E&&[^,;@\\\\]]+");

    private static final Map<String, Set<String>> CHOICES = Map.of(
            "securityProtocol", Set.of("PLAINTEXT", "SSL", "SASL_PLAINTEXT", "SASL_SSL"),
            "saslMechanism", Set.of("PLAIN", "SCRAM-SHA-256", "SCRAM-SHA-512", "OAUTHBEARER"),
            "registryKind", Set.of("none", "confluent"));

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final PermissionResolver permissions;
    private final RahdarProperties rahdar;

    /**
     * @param url the link, or null when the installation has no public address
     * @param path the same without the address
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreparedCluster(String url, String path, String next) {}

    @McpTool(
            name = TOOL,
            description = "A link to the filled-in form that registers a cluster. The person opens it, types the "
                    + "password, checks and registers. Never pass or ask for a secret.",
            annotations =
                    @McpTool.McpAnnotations(
                            readOnlyHint = true,
                            destructiveHint = false,
                            idempotentHint = true,
                            openWorldHint = false))
    public McpSchema.CallToolResult prepareCluster(
            @McpToolParam(required = true) String system,
            @McpToolParam(required = true, description = "JSON, by system: see rahdar_help") String connection,
            @McpToolParam(required = false) String name,
            @McpToolParam(required = false) String description) {
        String id = McpArgs.required("system", system).toLowerCase(Locale.ROOT);
        if (!FIELDS.containsKey(id)) {
            throw McpErrors.invalidParams(
                    "system must be one of: " + String.join(", ", new TreeSet<>(FIELDS.keySet())) + ".");
        }
        JsonNode body = connectionOf(id, McpArgs.required("connection", connection));
        withoutSecret("name", name);
        withoutSecret("description", description);
        return McpErrors.guard(() -> {
            if (!permissions.can(ClusterPermissions.CLUSTER_WRITE)) {
                throw new AccessDeniedException("Registering a cluster needs " + ClusterPermissions.CLUSTER_WRITE);
            }
            String path = "/clusters/new?system=" + id + parameter("name", name) + parameter("description", description)
                    + parameter("connection", body.toString());
            return new PreparedCluster(
                    rahdar.hasPublicUrl() ? rahdar.publicUrl() + path : null,
                    path,
                    "Give the person the link"
                            + (rahdar.hasPublicUrl() ? "" : ": this path on the address they open the console at")
                            + ". They check the addresses, type the secrets, press Check connection and then Register"
                            + " cluster. Afterwards read rahdar://clusters to see it.");
        });
    }

    private static JsonNode connectionOf(String system, String raw) {
        if (raw.length() > MAX_CONNECTION) {
            throw McpErrors.invalidParams("connection is longer than " + MAX_CONNECTION
                    + " characters. Leave out what the person can add in the form.");
        }
        JsonNode body;
        try {
            body = JSON.readTree(raw);
        } catch (JacksonException _) {
            // The parser's message quotes the text, which may hold a password.
            throw McpErrors.invalidParams("connection must be a JSON object.");
        }
        if (!body.isObject()) {
            throw McpErrors.invalidParams("connection must be a JSON object.");
        }
        check(system, "", body);
        String addresses = ADDRESSES.get(system);
        if (!body.path(addresses).isArray() || body.path(addresses).isEmpty()) {
            throw McpErrors.invalidParams("connection needs " + addresses + ", a list with at least one entry. Call "
                    + McpToolCatalog.HELP_TOOL + " with topic " + TOOL + " for the shape.");
        }
        if ("kafka".equals(system) && !body.has("securityProtocol")) {
            // The form would open on an unencrypted connection without an account, and nobody chose that.
            throw oneOf("securityProtocol");
        }
        return body;
    }

    /** Refuses a secret, an unknown field and an address with an account in it, and never repeats a value. */
    private static void check(String system, String object, JsonNode node) {
        Set<String> known = FIELDS.get(system).getOrDefault(object, Set.of());
        node.properties().forEach(entry -> {
            String field = entry.getKey();
            if (SECRETS.contains(field)) {
                throw McpErrors.invalidParams("Leave " + field
                        + " out: the person types it into the form. If it was a real one, tell them to change it.");
            }
            if (!known.contains(field)) {
                throw McpErrors.invalidParams((object.isEmpty() ? "connection" : object) + " for " + system
                        + " takes only: " + String.join(", ", new TreeSet<>(known)) + ".");
            }
            value(system, field, entry.getValue());
        });
    }

    private static void value(String system, String field, JsonNode value) {
        if (OBJECTS.contains(field)) {
            require(value.isObject(), field, "an object");
            check(system, field, value);
        } else if (LISTS.contains(field)) {
            require(value.isArray(), field, "a list");
            value.forEach(item -> item(system, field, item));
        } else {
            scalar(field, value);
        }
    }

    private static void item(String system, String field, JsonNode item) {
        if ("nodes".equals(field)) {
            require(item.isObject(), field, "a list of objects");
            check(system, field, item);
        } else {
            scalar(field, item);
        }
    }

    private static void scalar(String field, JsonNode value) {
        require(value.isString(), field, "text");
        String text = value.asString();
        if (ADDRESS_FIELDS.contains(field)) {
            if (AddressSecrets.hasAccount(text)
                    || !AddressSecrets.withoutSecrets(text).equals(text)) {
                throw McpErrors.invalidParams(
                        field + " has an account or a secret in the address. Leave it out: the person types it.");
            }
            require(ONE_ADDRESS.matcher(text).matches(), field, "one address in plain ASCII, a list item for each");
        }
        withoutSecret(field, text);
        if (CHOICES.containsKey(field) && !CHOICES.get(field).contains(text)) {
            throw oneOf(field);
        }
    }

    private static void withoutSecret(String field, String text) {
        if (text != null && !SecretRedactor.redact(text).equals(text)) {
            throw McpErrors.invalidParams(
                    field + " has a secret in it. Leave it out: the person types it into the form.");
        }
    }

    private static void require(boolean met, String field, String shape) {
        if (!met) {
            throw McpErrors.invalidParams(field + " must be " + shape + ".");
        }
    }

    private static McpError oneOf(String field) {
        return McpErrors.invalidParams(
                field + " must be one of: " + String.join(", ", new TreeSet<>(CHOICES.get(field))) + ".");
    }

    private static String parameter(String name, String value) {
        return value == null || value.isBlank()
                ? ""
                : "&" + name + "=" + URLEncoder.encode(value.strip(), StandardCharsets.UTF_8);
    }
}
