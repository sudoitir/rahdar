package io.github.sudoitir.rahdar.system.artemis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Hidden;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.support.ArtemisBrokers;
import io.github.sudoitir.rahdar.support.ArtemisBrokers.Broker;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What real brokers hide of their diverts, bridges and queues, by each of the two ways they guard them, and that what is
 * recommended ends it. A broker that hides nothing is never said to: with a retroactive address, whose divert is the
 * broker's own, a bridge of two workers, no divert at all, or two nodes (ADR-0304).
 */
class ArtemisListVisibilityBrokerTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final String ROLES = "ROLES-OF-TODAY,ROLE-OF-THE-ACCOUNT";
    private static final String BY_VIEW = "-Djavax.management.builder.initial="
            + "org.apache.activemq.artemis.core.server.management.ArtemisRbacMBeanServerBuilder";
    private static final String NO_AUTHORISATION = "<management-context xmlns=\"http://activemq.apache.org/schema\"/>";

    private static final String EVERYTHING = access("", "<access method=\"*\" roles=\"amq\"/>");

    /** Two diverts, a retroactive address, which has a divert too, and two bridges, one of them with two workers. */
    private static String brokerXml(String securitySettings) throws IOException {
        return Files.readString(Path.of("src/test/resources/artemis/cluster-node-1.xml"))
                .replace("</security-settings>", securitySettings + "</security-settings>")
                .replace("</address-settings>", """
                        <address-setting match="retro.#">
                          <retroactive-message-count>10</retroactive-message-count>
                        </address-setting>
                        </address-settings>
                        <diverts>
                          <divert name="audit">
                            <address>DLQ</address><forwarding-address>ExpiryQueue</forwarding-address>
                          </divert>
                          <divert name="copy">
                            <address>DLQ</address><forwarding-address>ExpiryQueue</forwarding-address>
                          </divert>
                        </diverts>
                        <bridges>
                          <bridge name="one">
                            <queue-name>DLQ</queue-name>
                            <static-connectors><connector-ref>self</connector-ref></static-connectors>
                          </bridge>
                          <bridge name="wide">
                            <queue-name>DLQ</queue-name><concurrency>2</concurrency>
                            <static-connectors><connector-ref>self</connector-ref></static-connectors>
                          </bridge>
                        </bridges>""")
                .replace(
                        "<address name=\"ExpiryQueue\">",
                        "<address name=\"retro.a\"><multicast/></address><address name=\"ExpiryQueue\">");
    }

    private static String access(String key, String entries) {
        return "<match domain=\"org.apache.activemq.artemis\"" + key + ">" + entries + "</match>";
    }

    private static String managementXml(String matches) {
        return "<management-context xmlns=\"http://activemq.apache.org/schema\"><authorisation>"
                + "<allowlist><entry domain=\"hawtio\"/></allowlist>"
                + "<default-access><access method=\"*\" roles=\"amq\"/></default-access>"
                + "<role-access>" + matches + "</role-access></authorisation></management-context>";
    }

    private static String view(String address, String roles) {
        return "<security-setting match=\"" + address + "\"><permission type=\"view\" roles=\"" + roles
                + "\"/><permission type=\"edit\" roles=\"amq\"/></security-setting>";
    }

    private static List<Hidden> hiddenBy(Broker... brokers) {
        ArtemisNodes nodes = mock(ArtemisNodes.class);
        ClusterDirectory directory = mock(ClusterDirectory.class);
        List<ClusterNode> known = new ArrayList<>();
        for (int i = 0; i < brokers.length; i++) {
            ClusterNode node = mock(ClusterNode.class);
            UUID id = UUID.randomUUID();
            when(node.getId()).thenReturn(id);
            when(node.getName()).thenReturn("broker-" + (i + 1));
            when(node.getNativeNodeId()).thenReturn("node-" + i);
            when(node.getActive()).thenReturn(true);
            when(node.getManagementUrl()).thenReturn(brokers[i].jolokiaUrl());
            ArtemisNode agent = brokers[i].jolokia();
            when(nodes.on(CLUSTER, id)).thenReturn(agent);
            known.add(node);
        }
        when(directory.nodes(CLUSTER)).thenReturn(known);
        return new ArtemisListVisibility(nodes, directory).find(CLUSTER).hidden();
    }

    private static List<Hidden> hiddenBy(String brokerXml, String managementXml, String javaArgs) {
        Broker broker = ArtemisBrokers.configured(brokerXml, managementXml, javaArgs);
        try {
            return hiddenBy(broker);
        } finally {
            broker.container().stop();
        }
    }

    private static void assertRoutesAndQueuesHidden(List<Hidden> hidden, String file) {
        assertThat(hidden)
                .extracting(Hidden::lists, h -> h.gap().certain(), h -> h.gap().reason())
                .containsExactly(
                        tuple(List.of("ROUTE"), true, "6 routes on broker-1 are hidden from this account"),
                        tuple(List.of("SUBSCRIPTION"), true, "broker-1 does not let this account list its queues"));
        assertThat(hidden).extracting(Hidden::gap).allSatisfy(gap -> {
            assertThat(gap.grant()).contains(file).contains("beside the roles");
            assertThat(gap.snippet()).contains(ROLES);
        });
    }

    private static String recommended(List<Hidden> hidden) {
        return String.join(
                "\n",
                hidden.stream()
                        .map(Hidden::gap)
                        .map(ListGap::snippet)
                        .map(s -> s.replace(ROLES, "others,amq").replace("ROLES-OF-TODAY", "amq"))
                        .toList());
    }

    @Test
    void managementXmlThatLeavesTheAccountOutIsNoticedAndWhatIsRecommendedEndsIt() throws IOException {
        String keyed = "<access method=\"*\" roles=\"others\"/>";
        List<Hidden> hidden = hiddenBy(
                brokerXml(""),
                managementXml(
                        access("", "<access method=\"list*\" roles=\"others\"/><access method=\"*\" roles=\"amq\"/>")
                                + access(" key=\"subcomponent=diverts\"", keyed)
                                + access(" key=\"component=bridges\"", keyed)),
                "");

        assertRoutesAndQueuesHidden(hidden, "etc/management.xml");

        // The entry of the queues goes into the match that is there; those of the routes are in place of the two.
        String entry = "<access method=\"listQueues\" roles=\"others,amq\"/>";
        assertThat(recommended(hidden)).contains(entry);
        String routes = hidden.getFirst().gap().snippet().replace(ROLES, "others,amq");
        assertThat(hiddenBy(
                        brokerXml(""),
                        managementXml(access(
                                        "",
                                        entry + "<access method=\"list*\" roles=\"others\"/>"
                                                + "<access method=\"get*\" roles=\"amq\"/>"
                                                + "<access method=\"is*\" roles=\"amq\"/>")
                                + routes),
                        ""))
                .isEmpty();
    }

    /** A role with {@code get*} and without {@code is*} lists the names and still loses every row. */
    @Test
    void aRowIsHiddenForOneAttributeThatIsRefused() throws IOException {
        List<Hidden> hidden = hiddenBy(
                brokerXml(""),
                managementXml(access(
                        "",
                        "<access method=\"list*\" roles=\"amq\"/><access method=\"get*\" roles=\"amq\"/>"
                                + "<access method=\"*\" roles=\"others\"/>")),
                "");

        assertThat(hidden)
                .singleElement()
                .satisfies(h ->
                        assertThat(h.gap().reason()).isEqualTo("6 routes on broker-1 are hidden from this account"));
    }

    @Test
    void aBrokerXmlThatGivesNoViewIsNoticedAndWhatIsRecommendedEndsIt() throws IOException {
        String others = view("mops.#", "amq")
                + view("mops.divert.#", "others")
                + view("mops.bridges.#", "others")
                + view("mops.broker.listQueues", "others");
        List<Hidden> hidden = hiddenBy(brokerXml(others), NO_AUTHORISATION, BY_VIEW);

        assertRoutesAndQueuesHidden(hidden, "etc/broker.xml");

        Broker broker = ArtemisBrokers.configured(
                brokerXml(view("mops.#", "amq") + recommended(hidden)), NO_AUTHORISATION, BY_VIEW);
        try {
            assertThat(hiddenBy(broker)).isEmpty();
            // A closer match replaces the edit permission of the wider one too, so the recommended one gives it again.
            ArtemisNode agent = broker.jolokia();
            String bridge = agent.search(MBeanNames.bridgesPattern(agent.resolveBrokerObjectName())).stream()
                    .filter(name -> name.contains("name=\"one\""))
                    .findFirst()
                    .orElseThrow();
            for (String operation : List.of("stop()", "start()")) {
                ManagementResponse answer = agent.single(ManagementRequest.exec(bridge, operation));
                assertThat(answer.ok()).as("%s: %s", operation, answer.error()).isTrue();
            }
        } finally {
            broker.container().stop();
        }
        // The names are refused too: there may be routes, and there may be none.
        List<Hidden> names = hiddenBy(
                brokerXml(others
                        + view("mops.broker.getDivertNames", "others")
                        + view("mops.broker.getBridgeNames", "others")),
                NO_AUTHORISATION,
                BY_VIEW);
        assertThat(names.getFirst().gap().certain()).isFalse();
        assertThat(names.getFirst().gap().reason())
                .isEqualTo("There may be routes on broker-1 that this account cannot see");
    }

    @Test
    void aBrokerThatHidesNothingIsNotSaidTo() throws IOException {
        assertThat(hiddenBy(brokerXml(""), managementXml(EVERYTHING), "")).isEmpty();
        // The pair has bridges of its own between its nodes, and no divert.
        assertThat(hiddenBy(ArtemisBrokers.clusterPair().toArray(Broker[]::new)))
                .isEmpty();
    }
}
