package io.github.sudoitir.rahdar.system.artemis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.feature.resources.mcp.ResourcesMcpReadTools;
import io.github.sudoitir.rahdar.platform.broker.Attempt;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService.Cause;
import io.github.sudoitir.rahdar.platform.clusters.ClusterService;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.ClusterDetail;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.ArtemisBrokers;
import io.github.sudoitir.rahdar.support.ArtemisBrokers.Broker;
import io.github.sudoitir.rahdar.support.ArtemisIntegrationTest;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.support.Registrations;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * A broker that keeps its diverts and its queue list from the account: every list made of them says so, with the grant,
 * until the account has the role (ADR-0304).
 */
@ExtendWith(AdminAuthenticationExtension.class)
class ArtemisListGapsRealBrokerTest extends PostgresIntegrationTest {

    private static final String QUEUES = " does not let this account list its queues";

    /** The role that {@link ArtemisBrokers#mayCreateDiverts} gives and takes. */
    private static final String MANAGEMENT = """
            <management-context xmlns="http://activemq.apache.org/schema">
              <authorisation>
                <allowlist><entry domain="hawtio"/></allowlist>
                <default-access><access method="*" roles="amq"/></default-access>
                <role-access>
                  <match domain="org.apache.activemq.artemis">
                    <access method="listQueues" roles="diverters"/>
                    <access method="*" roles="amq"/>
                  </match>
                  <match domain="org.apache.activemq.artemis" key="subcomponent=diverts">
                    <access method="*" roles="diverters"/>
                  </match>
                </role-access>
              </authorisation>
            </management-context>""";

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterService service;

    @Autowired
    ClusterFeatureService features;

    @Autowired
    ClusterRepository clusters;

    @Autowired
    ResourcesMcpReadTools resourceTools;

    @Autowired
    JdbcClient jdbc;

    private MockMvc mvc;

    private String read(String path) throws Exception {
        var response = mvc.perform(get("/api/v1/" + path)).andReturn().getResponse();
        assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
        return response.getContentAsString();
    }

    private static List<String> reasons(String json) {
        return JsonPath.read(json, "$..gaps[*].reason");
    }

    @Test
    void everyListOfWhatIsRefusedSaysSoUntilTheAccountHasTheRole() throws Exception {
        mvc = webAppContextSetup(webContext).build();
        String xml = Files.readString(Path.of("src/test/resources/artemis/cluster-node-1.xml"))
                .replace(
                        "</address-settings>",
                        "</address-settings><diverts><divert name=\"audit\"><address>DLQ</address>"
                                + "<forwarding-address>ExpiryQueue</forwarding-address></divert></diverts>");
        Broker broker = ArtemisBrokers.configured(xml, MANAGEMENT, "");
        String name = "artemis-gaps-" + UUID.randomUUID().toString().substring(0, 8);
        UUID cluster = null;
        try {
            cluster = ((Attempt.Ok<ClusterDetail>) service.register(Registrations.artemis(
                            List.of(broker.jolokiaUrl()),
                            name,
                            null,
                            new RegisterClusterRequest.Credentials(
                                    ArtemisIntegrationTest.BROKER_USER, ArtemisIntegrationTest.BROKER_PASSWORD),
                            null,
                            null,
                            null,
                            null,
                            false)))
                    .value()
                    .id();
            String of = "clusters/" + cluster + "/";
            UUID id = cluster;

            await().pollInSameThread().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                features.assess(id, Cause.EVENT);
                String routes = read(of + "routes");
                assertThat(JsonPath.<List<Object>>read(routes, "$.data")).isEmpty();
                assertThat(reasons(routes))
                        .singleElement()
                        .asString()
                        .startsWith("1 route on ")
                        .endsWith(" is hidden from this account");
                assertThat(JsonPath.<String>read(routes, "$.gaps[0].snippet")).contains("key=\"subcomponent=diverts\"");
            });
            for (String path : List.of("subscriptions", "consumer-health")) {
                assertThat(reasons(read(of + path)))
                        .as(path)
                        .singleElement()
                        .asString()
                        .endsWith(QUEUES);
            }
            assertThat(reasons(read("subscriptions?cluster=" + cluster)))
                    .singleElement()
                    .asString()
                    .startsWith(name + ": ")
                    .endsWith(QUEUES);
            // As the scrape does once it has read the brokers' address settings, which this test does not wait for.
            jdbc.sql("INSERT INTO discovery_status (cluster_id, dead_letters_read_at) VALUES (?, now())"
                            + " ON CONFLICT (cluster_id) DO UPDATE SET dead_letters_read_at = now()")
                    .param(cluster)
                    .update();
            assertThat(reasons(read(of + "dead-letters")))
                    .singleElement()
                    .asString()
                    .endsWith(QUEUES);
            JsonMapper json = JsonMapper.builder().build();
            assertThat(json.writeValueAsString(resourceTools
                            .listResources(cluster.toString(), "route", null, null, null)
                            .structuredContent()))
                    .contains("is hidden from this account", "etc/management.xml");
            assertThat(json.writeValueAsString(resourceTools
                            .listResources(cluster.toString(), "subscription", null, null, null)
                            .structuredContent()))
                    .contains(QUEUES);

            ArtemisBrokers.mayCreateDiverts(broker, true);
            await().pollInSameThread().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                features.assess(id, Cause.EVENT);
                String routes = read(of + "routes");
                assertThat(JsonPath.<List<String>>read(routes, "$.data[*].name"))
                        .containsExactly("audit");
                assertThat(routes).doesNotContain("\"gaps\"");
            });
            for (String path : List.of("subscriptions", "consumer-health", "dead-letters")) {
                assertThat(read(of + path)).as(path).doesNotContain("\"gaps\"");
            }
        } finally {
            if (cluster != null) {
                clusters.deleteById(cluster);
            }
            broker.container().stop();
        }
    }
}
