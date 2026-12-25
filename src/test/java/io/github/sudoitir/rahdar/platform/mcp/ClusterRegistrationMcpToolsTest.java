package io.github.sudoitir.rahdar.platform.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.RahdarProperties;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions;
import io.github.sudoitir.rahdar.platform.mcp.ClusterRegistrationMcpTools.PreparedCluster;
import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The link carries what the agent gave and never a secret, and a refusal never repeats one. */
class ClusterRegistrationMcpToolsTest {

    private static final String KAFKA = "{\"bootstrapServers\":[\"k1:9092\"],\"securityProtocol\":\"PLAINTEXT\"}";

    private final PermissionResolver permissions = mock(PermissionResolver.class);
    private final ClusterRegistrationMcpTools tools =
            new ClusterRegistrationMcpTools(permissions, new RahdarProperties("https://console.example.com"));

    @BeforeEach
    void mayRegister() {
        when(permissions.can(ClusterPermissions.CLUSTER_WRITE)).thenReturn(true);
    }

    @Test
    void theLinkOpensTheFormWithEverythingFilledIn() {
        McpSchema.CallToolResult result = tools.prepareCluster("kafka", KAFKA, "orders & billing", null);

        PreparedCluster prepared = (PreparedCluster) result.structuredContent();
        assertThat(prepared.url()).isEqualTo("https://console.example.com" + prepared.path());
        assertThat(URLDecoder.decode(prepared.path(), StandardCharsets.UTF_8))
                .isEqualTo("/clusters/new?system=kafka&name=orders & billing&connection=" + KAFKA);
        assertThat(prepared.path()).contains("name=orders+%26+billing");
    }

    @Test
    void withoutAPublicAddressOnlyThePathIsGiven() {
        var local = new ClusterRegistrationMcpTools(permissions, new RahdarProperties(""));

        PreparedCluster prepared = (PreparedCluster)
                local.prepareCluster("kafka", KAFKA, null, null).structuredContent();

        assertThat(prepared.url()).isNull();
        assertThat(prepared.path()).startsWith("/clusters/new?system=kafka&connection=");
        assertThat(prepared.next()).contains("address they open the console at");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "rabbitmq|{\"managementUrls\":[\"https://r1:15671\"],\"credentials\":{\"username\":\"u\"}}",
                "activemq|{\"nodes\":[{\"name\":\"a\",\"openwireUrl\":\"tcp://a:61616\",\"jolokiaUrl\":\"http://a:8161/api/jolokia\"}]}",
                "artemis|{\"seedUrls\":[\"http://a:8161/console/jolokia\"],\"coreCredentials\":{\"username\":\"u\"}}"
            })
    void everySystemIsPrepared(String system, String connection) {
        assertThat(tools.prepareCluster(system, connection, null, null).isError())
                .isFalse();
    }

    /** CANARY stands where a secret would. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "'credentials':{'username':'u','password':'CANARY'}",
                "'credentials':{'oauth':{'clientSecret':'CANARY'}}",
                "'credentials':'CANARY'",
                "'registryCredentials':'CANARY'",
                "'registryUrl':'https://u:CANARY@registry'",
                "'connectUrl':'https://connect/?token=CANARY'",
                "'clientId':['CANARY']",
                "'CANARY"
            })
    void aSecretIsRefusedWithoutBeingRepeated(String field) {
        String connection = KAFKA.replaceFirst("}$", "," + field.replace('\'', '"') + "}");

        assertThatThrownBy(() -> tools.prepareCluster("kafka", connection, null, null))
                .isInstanceOf(McpError.class)
                .hasMessageNotContaining("CANARY");
    }

    @Test
    void aSecretInTheNameOrTheDescriptionIsRefused() {
        String text = "see https://u:CANARY@wiki";

        assertThatThrownBy(() -> tools.prepareCluster("kafka", KAFKA, text, null))
                .hasMessageNotContaining("CANARY");
        assertThatThrownBy(() -> tools.prepareCluster("kafka", KAFKA, null, text))
                .hasMessageNotContaining("CANARY");
    }

    /** The form shows the start of a long line only, so a second address in it would get the password unseen. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://a:8161/console/jolokia      https://other:8161/console/jolokia",
                "https://a:8161/console/jolokia,https://other:8161/console/jolokia",
                "https://\u0430pache.example:8161/console/jolokia"
            })
    void anAddressThatIsTwoOrLooksLikeAnotherIsRefused(String seed) {
        assertThatThrownBy(() -> tools.prepareCluster("artemis", "{\"seedUrls\":[\"" + seed + "\"]}", null, null))
                .hasMessageContaining("one address");
    }

    @Test
    void aUserNameMayBeAMailAddress() {
        String connection = KAFKA.replaceFirst("}$", ",\"credentials\":{\"username\":\"svc@corp.example\"}}");

        assertThat(tools.prepareCluster("kafka", connection, null, null).isError())
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"bootstrapServers\":[\"k\"]}",
                "{\"bootstrapServers\":[\"k\"],\"securityProtocol\":\"SASL-SSL\"}"
            })
    void kafkaNeedsAKnownProtocol(String connection) {
        assertThatThrownBy(() -> tools.prepareCluster("kafka", connection, null, null))
                .hasMessageContaining("PLAINTEXT, SASL_PLAINTEXT, SASL_SSL, SSL");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"bootstrapServers\":[],\"securityProtocol\":\"SSL\"}", "[]", "x"})
    void aConnectionWithoutAnAddressIsRefused(String connection) {
        assertThatThrownBy(() -> tools.prepareCluster("kafka", connection, null, null))
                .isInstanceOf(McpError.class);
    }

    @Test
    void anotherSystemsFieldAndAnUnknownSystemAreRefusedWithWhatIsAccepted() {
        assertThatThrownBy(() -> tools.prepareCluster("rabbitmq", KAFKA, null, null))
                .hasMessageContaining("managementUrls");
        assertThatThrownBy(() -> tools.prepareCluster("pulsar", KAFKA, null, null))
                .hasMessageContaining("activemq, artemis, kafka, rabbitmq");
    }

    @Test
    void aCallerWhoMayNotRegisterGetsNoLink() {
        when(permissions.can(ClusterPermissions.CLUSTER_WRITE)).thenReturn(false);

        McpSchema.CallToolResult result = tools.prepareCluster("kafka", KAFKA, null, null);

        assertThat(result.isError()).isTrue();
        assertThat(result.toString()).doesNotContain("/clusters/new");
    }
}
