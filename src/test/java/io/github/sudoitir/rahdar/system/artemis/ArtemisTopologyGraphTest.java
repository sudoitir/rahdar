package io.github.sudoitir.rahdar.system.artemis;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerVersion;
import io.github.sudoitir.rahdar.platform.broker.ManagementUrlProblem;
import io.github.sudoitir.rahdar.platform.broker.ManagementUrlSource;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.LogicalNodeView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeEndpointView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.TopologyView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyActionKey;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFact;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The words and marks of an Artemis endpoint, pinned by the cases the topology screen used to carry itself. */
class ArtemisTopologyGraphTest {

    private static final Instant SEEN = Instant.parse("2026-09-30T14:00:00Z");

    /** An endpoint that is a serving primary, changed field by field. */
    private record Ep(
            String name,
            String jolokiaUrl,
            String coreUrl,
            String haRole,
            String state,
            boolean active,
            Boolean replicaSync,
            String version,
            BrokerVersion.Support support,
            String lastError,
            BrokerConnectionException.Kind errorKind,
            Instant seen,
            ManagementUrlSource source,
            ManagementUrlProblem problem,
            boolean manageable,
            String nodeId) {

        static Ep primary() {
            return new Ep(
                    "broker-a",
                    "http://broker-a:8161/jolokia",
                    "broker-a:61616",
                    "PRIMARY",
                    "STARTED",
                    true,
                    null,
                    "2.44.0",
                    BrokerVersion.Support.SUPPORTED,
                    null,
                    null,
                    SEEN,
                    null,
                    null,
                    true,
                    "NID");
        }

        static Ep backup() {
            return primary().named("broker-b").role("BACKUP").passive(true);
        }

        Ep named(String n) {
            return new Ep(
                    n,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    state,
                    active,
                    replicaSync,
                    version,
                    support,
                    lastError,
                    errorKind,
                    seen,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        Ep role(String r) {
            return new Ep(
                    name,
                    jolokiaUrl,
                    coreUrl,
                    r,
                    state,
                    active,
                    replicaSync,
                    version,
                    support,
                    lastError,
                    errorKind,
                    seen,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        Ep passive(Boolean sync) {
            return new Ep(
                    name,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    state,
                    false,
                    sync,
                    version,
                    support,
                    lastError,
                    errorKind,
                    seen,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        Ep state(String s) {
            return new Ep(
                    name,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    s,
                    active,
                    replicaSync,
                    version,
                    support,
                    lastError,
                    errorKind,
                    seen,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        Ep error(String e) {
            return new Ep(
                    name,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    state,
                    active,
                    replicaSync,
                    version,
                    support,
                    e,
                    errorKind,
                    seen,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        Ep rejected() {
            return new Ep(
                    name,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    state,
                    active,
                    replicaSync,
                    version,
                    support,
                    "401",
                    BrokerConnectionException.Kind.CREDENTIALS_REJECTED,
                    seen,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        Ep urls(String jolokia, String core) {
            return new Ep(
                    name,
                    jolokia,
                    core,
                    haRole,
                    state,
                    active,
                    replicaSync,
                    version,
                    support,
                    lastError,
                    errorKind,
                    seen,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        Ep version(String v, BrokerVersion.Support s) {
            return new Ep(
                    name,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    state,
                    active,
                    replicaSync,
                    v,
                    s,
                    lastError,
                    errorKind,
                    seen,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        Ep origin(ManagementUrlSource so, ManagementUrlProblem p) {
            return new Ep(
                    name,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    state,
                    active,
                    replicaSync,
                    version,
                    support,
                    lastError,
                    errorKind,
                    seen,
                    so,
                    p,
                    manageable,
                    nodeId);
        }

        Ep serving() {
            return new Ep(
                    name,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    state,
                    true,
                    true,
                    version,
                    support,
                    lastError,
                    errorKind,
                    seen,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        Ep unmanaged() {
            return new Ep(
                    name,
                    null,
                    coreUrl,
                    haRole,
                    state,
                    false,
                    replicaSync,
                    version,
                    support,
                    "ignored",
                    errorKind,
                    seen,
                    source,
                    problem,
                    false,
                    nodeId);
        }

        Ep neverSeen() {
            return new Ep(
                    name,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    state,
                    active,
                    replicaSync,
                    version,
                    support,
                    lastError,
                    errorKind,
                    null,
                    source,
                    problem,
                    manageable,
                    nodeId);
        }

        NodeEndpointView view() {
            return new NodeEndpointView(
                    UUID.nameUUIDFromBytes(name.getBytes()),
                    name,
                    nodeId,
                    jolokiaUrl,
                    coreUrl,
                    haRole,
                    state,
                    active,
                    replicaSync,
                    version,
                    support,
                    lastError,
                    errorKind,
                    seen,
                    source,
                    problem,
                    false,
                    manageable);
        }
    }

    private static TopologyGraphView graph(String splitBrain, boolean behind, Ep... endpoints) {
        return ArtemisTopologyGraph.build(
                new TopologyView(
                        UUID.randomUUID(),
                        List.of(new LogicalNodeView(
                                "NID",
                                splitBrain,
                                behind,
                                Arrays.stream(endpoints).map(Ep::view).toList()))),
                SEEN);
    }

    private static TopologyNode node(TopologyGraphView graph, String name) {
        return graph.nodes().stream()
                .filter(n -> n.name().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static String fact(TopologyNode node, String key) {
        return node.facts().stream()
                .filter(f -> f.key().equals(key))
                .map(TopologyFact::value)
                .findFirst()
                .orElseThrow();
    }

    @Test
    void aServingPrimaryIsLive() {
        TopologyNode a = node(graph("NONE", false, Ep.primary(), Ep.backup().passive(true)), "broker-a");
        assertThat(a.mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(a.state()).isEqualTo("Serving");
        assertThat(a.tone()).isEqualTo(TopologyTone.OK);
        assertThat(a.role()).isEqualTo("Primary");
        assertThat(a.endpointIds()).hasSize(1);
    }

    @Test
    void roleWordsFollowTheHaDesignation() {
        assertThat(node(graph("NONE", false, Ep.primary().role("NONE")), "broker-a")
                        .role())
                .isEqualTo("Standalone");
        assertThat(node(graph("NONE", false, Ep.primary().role("SOMETHING_NEW")), "broker-a")
                        .role())
                .isEqualTo("Unknown");
    }

    @Test
    void twoServingNodesAreASplitBrainAndEachNamesTheOther() {
        TopologyGraphView g =
                graph("CRITICAL", false, Ep.primary(), Ep.primary().named("broker-x"));
        TopologyNode a = node(g, "broker-a");
        assertThat(a.mark()).isEqualTo(TopologyMark.SPLIT);
        assertThat(a.tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(fact(a, "liveness")).isEqualTo("Split brain: serving alongside broker-x");
        assertThat(fact(a, "pair")).isEqualTo("paired with broker-x, split brain: both serving");
        assertThat(g.groups().get(0).tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(g.groups().get(0).words()).isEqualTo("Split brain: two nodes are serving");
        assertThat(g.edges().get(0).broken()).isTrue();
        assertThat(g.strip().tone()).isEqualTo(TopologyTone.DANGER);
    }

    @Test
    void aSuspectedSplitBrainIsStillLiveWithTheSuspicionInWords() {
        TopologyGraphView g = graph("SUSPECTED", false, Ep.primary(), Ep.backup());
        TopologyNode a = node(g, "broker-a");
        assertThat(a.mark()).isEqualTo(TopologyMark.LIVE);
        assertThat(a.tone()).isEqualTo(TopologyTone.WARN);
        assertThat(fact(a, "liveness")).contains("split brain suspected");
        assertThat(fact(a, "pair")).isEqualTo("paired with broker-b, split brain suspected");
        assertThat(g.groups().get(0).tone()).isEqualTo(TopologyTone.WARN);
    }

    @Test
    void aBackupInStepIsReplicatingAndInSync() {
        TopologyGraphView g = graph("NONE", false, Ep.primary(), Ep.backup());
        TopologyNode b = node(g, "broker-b");
        assertThat(fact(b, "liveness")).isEqualTo("Replicating, in sync");
        assertThat(b.tone()).isEqualTo(TopologyTone.OK);
        assertThat(b.mark()).isEqualTo(TopologyMark.STANDBY);
        assertThat(g.edges()).singleElement().satisfies(e -> {
            assertThat(e.id()).isEqualTo("replication:artemis:broker:broker-a|artemis:broker:broker-b");
            assertThat(e.directed()).isTrue();
            assertThat(e.tone()).isEqualTo(TopologyTone.OK);
            assertThat(e.words()).isEqualTo("Replicating, in sync");
        });
    }

    @Test
    void aBackupThatIsNotInSyncIsNotCaughtUp() {
        TopologyGraphView g = graph("NONE", true, Ep.primary(), Ep.backup().passive(false));
        TopologyNode b = node(g, "broker-b");
        assertThat(b.mark()).isEqualTo(TopologyMark.BEHIND);
        assertThat(b.tone()).isEqualTo(TopologyTone.WARN);
        assertThat(fact(b, "liveness")).isEqualTo("Not caught up");
        assertThat(fact(b, "pair")).isEqualTo("paired with broker-a, replication behind");
        assertThat(g.edges().get(0).tone()).isEqualTo(TopologyTone.WARN);
        assertThat(g.groups().get(0).words()).isEqualTo("Replication is behind");
    }

    @Test
    void aPassiveNodeWhoseReplicationIsNotReportedIsOnStandbyAndNeverOk() {
        TopologyGraphView g = graph("NONE", false, Ep.primary(), Ep.backup().passive(null));
        TopologyNode b = node(g, "broker-b");
        assertThat(b.state()).isEqualTo("Standby");
        assertThat(fact(b, "pair")).isEqualTo("paired with broker-a, replication not reported");
        assertThat(g.edges().get(0).tone()).isEqualTo(TopologyTone.UNKNOWN);
    }

    @Test
    void aStoppedNodeIsDown() {
        TopologyNode a = node(graph("NONE", false, Ep.primary().state("STOPPED").passive(null)), "broker-a");
        assertThat(a.state()).isEqualTo("Stopped");
        assertThat(a.mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(a.tone()).isEqualTo(TopologyTone.WARN);
    }

    @Test
    void anUnreachableNodeSaysSoWithTheError() {
        TopologyGraphView g = graph("NONE", false, Ep.primary().error("connection refused"));
        TopologyNode a = node(g, "broker-a");
        assertThat(a.state()).isEqualTo("Unreachable");
        assertThat(fact(a, "liveness")).isEqualTo("Unreachable: connection refused");
        assertThat(a.reason()).isEqualTo("connection refused");
        assertThat(fact(a, "lastError")).isEqualTo("connection refused");
        assertThat(a.mark()).isEqualTo(TopologyMark.DOWN);
        assertThat(g.attention()).anySatisfy(row -> assertThat(row.subject()).isEqualTo("broker-a"));
        assertThat(g.complete()).isFalse();
    }

    @Test
    void rejectedCredentialsAreNamedAsSuch() {
        TopologyNode a = node(graph("NONE", false, Ep.primary().rejected()), "broker-a");
        assertThat(a.state()).isEqualTo("Credentials rejected");
        assertThat(fact(a, "liveness")).isEqualTo("The broker rejected the management account");
    }

    @Test
    void aNodeWithNoManagementUrlIsNotPolledAndThatOutranksEverythingElse() {
        TopologyGraphView g = graph("NONE", false, Ep.primary().unmanaged());
        TopologyNode a = node(g, "broker-a");
        assertThat(fact(a, "liveness")).isEqualTo("Not polled: no management URL");
        assertThat(a.mark()).isEqualTo(TopologyMark.UNMANAGED);
        assertThat(a.tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(a.actions()).singleElement().satisfies(action -> {
            assertThat(action.key()).isEqualTo(TopologyActionKey.ADD_MANAGEMENT_URL);
        });
        assertThat(g.groups().get(0).tone()).isEqualTo(TopologyTone.UNKNOWN);
    }

    @Test
    void aPairNamesItsPartnerAndALoneNodeHasNoPair() {
        TopologyGraphView g = graph("NONE", false, Ep.primary(), Ep.backup());
        assertThat(fact(node(g, "broker-a"), "pair")).isEqualTo("paired with broker-b, in sync");
        assertThat(fact(node(g, "broker-b"), "pair")).isEqualTo("paired with broker-a, in sync");
        assertThat(fact(node(graph("NONE", false, Ep.primary().role("NONE")), "broker-a"), "pair"))
                .isEqualTo("no pair (standalone)");
        assertThat(fact(node(graph("NONE", false, Ep.backup()), "broker-b"), "pair"))
                .isEqualTo("no pair: its primary is not seen");
    }

    @Test
    void theVersionIsFlaggedWhenOutsideWhatIsSupported() {
        TopologyNode old = node(
                graph("NONE", false, Ep.primary().version("2.31.2", BrokerVersion.Support.BELOW_MINIMUM)), "broker-a");
        assertThat(fact(old, "version")).isEqualTo("2.31.2 (unsupported)");
        assertThat(old.facts().stream()
                        .filter(f -> f.key().equals("version"))
                        .findFirst()
                        .orElseThrow()
                        .hint())
                .isEqualTo("unsupported release: older than Rahdar supports");
        TopologyNode newer = node(
                graph("NONE", false, Ep.primary().version("2.60.0", BrokerVersion.Support.NEWER_THAN_TESTED)),
                "broker-a");
        assertThat(fact(newer, "version")).isEqualTo("2.60.0 (untested)");
        assertThat(fact(
                        node(
                                graph("NONE", false, Ep.primary().version(null, BrokerVersion.Support.UNKNOWN)),
                                "broker-a"),
                        "version"))
                .isEqualTo("Unknown");
    }

    private static final BrokerVersion.Support OK = BrokerVersion.Support.SUPPORTED;

    private static LogicalNodeView pairOf(String nodeId, String splitBrain, Ep... endpoints) {
        return new LogicalNodeView(
                nodeId,
                splitBrain,
                false,
                Arrays.stream(endpoints).map(Ep::view).toList());
    }

    private static TopologyGraphView graphOf(LogicalNodeView... pairs) {
        return ArtemisTopologyGraph.build(new TopologyView(UUID.randomUUID(), List.of(pairs)), SEEN);
    }

    @Test
    void aBackupOnTheNextVersionMakesThePairWarnAndTheTopologyNoteNamesTheVersions() {
        TopologyGraphView graph = graph(
                "NONE",
                false,
                Ep.primary().version("2.43.0", OK),
                Ep.backup().passive(true).version("2.44.0", OK));

        assertThat(graph.groups()).singleElement().satisfies(group -> {
            assertThat(group.words()).isEqualTo("Mixed versions: 2.43.0 and 2.44.0");
            assertThat(group.tone()).isEqualTo(TopologyTone.WARN);
        });
        assertThat(graph.notes())
                .containsExactly("Mixed versions: 2.43.0 on 1 node, 2.44.0 on 1 node. An upgrade may be in progress.");
    }

    @Test
    void equalVersionsAddNoNoteAndLeaveTheWordsAlone() {
        TopologyGraphView graph = graph("NONE", false, Ep.primary(), Ep.backup().passive(true));

        assertThat(graph.notes()).isEmpty();
        assertThat(graph.groups()).singleElement().satisfies(group -> {
            assertThat(group.words()).isNull();
            assertThat(group.tone()).isEqualTo(TopologyTone.OK);
        });
    }

    @Test
    void aNodeWithoutAVersionIsNotCountedAndNotMentioned() {
        TopologyGraphView graph = graph(
                "NONE",
                false,
                Ep.primary().version("2.44.0", OK),
                Ep.backup().passive(true).version(null, BrokerVersion.Support.UNKNOWN));

        assertThat(graph.notes()).isEmpty();
        assertThat(graph.groups().getFirst().words()).isNull();
    }

    @Test
    void threeVersionsAcrossGroupsAreCountedInNaturalOrderAndEachGroupNamesItsOwn() {
        TopologyGraphView graph = graphOf(
                pairOf(
                        "N1",
                        "NONE",
                        Ep.primary().named("a1").version("2.9.0", OK),
                        Ep.backup().named("a2").version("2.43.0", OK)),
                pairOf(
                        "N2",
                        "NONE",
                        Ep.primary().named("b1").version("2.44.0", OK),
                        Ep.backup().named("b2").version("2.44.0", OK)));

        assertThat(graph.notes())
                .containsExactly(
                        "Mixed versions: 2.9.0 on 1 node, 2.43.0 on 1 node, 2.44.0 on 2 nodes. An upgrade may be in progress.");
        assertThat(graph.groups())
                .satisfiesExactly(
                        first -> {
                            assertThat(first.words()).isEqualTo("Mixed versions: 2.9.0 and 2.43.0");
                            assertThat(first.tone()).isEqualTo(TopologyTone.WARN);
                        },
                        second -> {
                            assertThat(second.words()).isNull();
                            assertThat(second.tone()).isEqualTo(TopologyTone.OK);
                        });
    }

    @Test
    void aNodeThatDidNotAnswerKeepsItsStaleVersionOutOfTheMixedVersions() {
        TopologyGraphView graph = graph(
                "NONE",
                false,
                Ep.primary().version("2.43.0", OK),
                Ep.backup().version("2.44.0", OK).error("connection refused"));

        assertThat(graph.notes()).isEmpty();
        assertThat(graph.groups().getFirst().words()).isEqualTo("Replication state unknown: broker-b not reached");
    }

    @Test
    void aStoppedOrUnpolledNodeIsNotCountedEither() {
        TopologyGraphView stopped = graph(
                "NONE",
                false,
                Ep.primary().version("2.43.0", OK),
                Ep.backup().version("2.44.0", OK).state("STOPPED"));
        assertThat(stopped.notes()).isEmpty();
    }

    @Test
    void aPairIsNamedAfterItsConfiguredPrimaryWithoutThePort() {
        assertThat(graph("NONE", false, Ep.primary(), Ep.backup())
                        .groups()
                        .getFirst()
                        .label())
                .isEqualTo("broker-a pair");
        assertThat(graph("NONE", false, Ep.primary().named("artemis-tertiary:8161"), Ep.backup())
                        .groups()
                        .getFirst()
                        .label())
                .isEqualTo("artemis-tertiary pair");
    }

    @Test
    void aPairWithNoDesignatedPrimaryIsNamedAfterItsSortedMembers() {
        assertThat(graph("NONE", false, Ep.backup().role("NONE"), Ep.primary().role("NONE"))
                        .groups()
                        .getFirst()
                        .label())
                .isEqualTo("broker-a and broker-b");
    }

    @Test
    void theConfiguredPrimaryIsTheFirstTileEvenWhenItsBackupServes() {
        TopologyGraphView g =
                graph("NONE", false, Ep.backup().serving(), Ep.primary().passive(null));

        assertThat(g.nodes()).extracting(TopologyNode::name).containsExactly("broker-a", "broker-b");
    }

    @Test
    void aPairThatIsAlreadyDangerousKeepsDangerWhenItsVersionsDiffer() {
        TopologyGraphView graph = graph(
                "CRITICAL",
                false,
                Ep.primary().version("2.43.0", OK),
                Ep.backup().version("2.44.0", OK));

        assertThat(graph.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(graph.groups().getFirst().words()).contains("Mixed versions: 2.43.0 and 2.44.0");
    }

    @Test
    void theAddressIsTheManagementHostAndPortThenTheCoreUrl() {
        assertThat(fact(node(graph("NONE", false, Ep.primary()), "broker-a"), "address"))
                .isEqualTo("broker-a:8161");
        assertThat(fact(
                        node(
                                graph("NONE", false, Ep.primary().urls("https://broker.example/jolokia", "x:1")),
                                "broker-a"),
                        "address"))
                .isEqualTo("broker.example");
        assertThat(fact(node(graph("NONE", false, Ep.primary().urls("not a url", "x:1")), "broker-a"), "address"))
                .isEqualTo("not a url");
        assertThat(fact(node(graph("NONE", false, Ep.primary().urls(null, "broker-a:61616")), "broker-a"), "address"))
                .isEqualTo("broker-a:61616");
        assertThat(fact(node(graph("NONE", false, Ep.primary().urls(null, null)), "broker-a"), "address"))
                .isEqualTo("Not reported");
    }

    @Test
    void sayHowTheNodeWasFound() {
        assertThat(fact(
                        node(graph("NONE", false, Ep.primary().origin(ManagementUrlSource.MANUAL, null)), "broker-a"),
                        "origin"))
                .isEqualTo("Management URL set by hand");
        assertThat(fact(
                        node(graph("NONE", false, Ep.primary().origin(ManagementUrlSource.DERIVED, null)), "broker-a"),
                        "origin"))
                .isEqualTo("Derived from the management URL pattern");
        assertThat(fact(
                        node(graph("NONE", false, Ep.primary().origin(ManagementUrlSource.SEED, null)), "broker-a"),
                        "origin"))
                .isEqualTo("From the registered seed address");
        assertThat(fact(
                        node(
                                graph("NONE", false, Ep.primary().origin(null, ManagementUrlProblem.OTHER_BROKER)),
                                "broker-a"),
                        "origin"))
                .isEqualTo("No management URL: a different broker answered at the address the pattern gives");
        assertThat(fact(node(graph("NONE", false, Ep.primary()), "broker-a"), "origin"))
                .isEqualTo("No management URL yet");
    }

    @Test
    void lastSeenSortsOnTheRawTimestampAndAnUnseenNodeIsTheOldest() {
        TopologyNode seen = node(graph("NONE", false, Ep.primary()), "broker-a");
        TopologyFact seenFact = seen.facts().stream()
                .filter(f -> f.key().equals("seen"))
                .findFirst()
                .orElseThrow();
        assertThat(seenFact.sort()).isEqualTo(SEEN.toEpochMilli());
        assertThat(seenFact.value()).isEqualTo(SEEN.toString());
        TopologyFact never = node(graph("NONE", false, Ep.primary().neverSeen()), "broker-a").facts().stream()
                .filter(f -> f.key().equals("seen"))
                .findFirst()
                .orElseThrow();
        assertThat(never.value()).isNull();
        assertThat(never.sort()).isEqualTo(0L);
        assertThat(never.hint()).isEqualTo("Never answered");
    }

    @Test
    void thePairVerdictCountsWhoServes() {
        assertThat(graph("NONE", false, Ep.primary(), Ep.backup())
                        .groups()
                        .get(0)
                        .words())
                .isNull();
        assertThat(graph("NONE", false, Ep.primary().role("NONE"))
                        .groups()
                        .get(0)
                        .words())
                .isNull();
        assertThat(graph("NONE", false, Ep.primary(), Ep.backup())
                        .groups()
                        .get(0)
                        .tone())
                .isEqualTo(TopologyTone.OK);
    }

    @Test
    void aPairNobodyServesIsDangerousNotOk() {
        TopologyGraphView g = graph("NONE", false, Ep.primary().passive(null).state("STARTED"), Ep.backup());
        assertThat(g.groups().get(0).tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(g.strip().tone()).isEqualTo(TopologyTone.DANGER);
    }

    @Test
    void anEmptyTopologyIsUnknownAndIncompleteNeverOk() {
        TopologyGraphView g = ArtemisTopologyGraph.build(new TopologyView(UUID.randomUUID(), List.of()), SEEN);
        assertThat(g.strip().tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(g.complete()).isFalse();
        assertThat(g.incompleteReason()).isEqualTo("No node is registered.");
    }

    @Test
    void measuresAreTheDriversLoadByEndpointAndNotReportedWhereAbsent() {
        Ep a = Ep.primary();
        TopologyView view = new TopologyView(
                UUID.randomUUID(),
                List.of(new LogicalNodeView(
                        "NID", "NONE", false, List.of(a.view(), Ep.backup().view()))));
        Map<String, Attributes> loads = Map.of(
                a.view().id().toString(),
                Attributes.builder()
                        .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(100))
                        .put(MetricKeys.NODE_MEMORY_LIMIT, MetricValue.exact(400))
                        .build());
        TopologyGraphView g = ArtemisTopologyGraph.build(view, SEEN, loads);
        TopologyNode served = node(g, "broker-a");
        assertThat(served.measures().get(0).value()).isEqualTo(100.0);
        assertThat(served.measures().get(0).limit()).isEqualTo(400.0);
        assertThat(served.measures().get(1).value()).isNull();
        assertThat(served.measures().get(1).reason()).isNull();
        assertThat(node(g, "broker-b").measures())
                .allSatisfy(m -> assertThat(m.reason()).isEqualTo("Node not reached"));
        assertThat(ArtemisTopologyGraph.build(view, SEEN, null).nodes().get(0).measures())
                .allSatisfy(m -> assertThat(m.reason()).isEqualTo("Load was not read"));
    }

    @Test
    void aPrimaryDownWithItsBackupServingIsAWarningNotCritical() {
        TopologyGraphView g = graph(
                "NONE",
                false,
                Ep.primary().error("connection refused"),
                Ep.backup().serving());

        assertThat(g.groups().getFirst().tone()).isEqualTo(TopologyTone.WARN);
        assertThat(g.groups().getFirst().words()).isEqualTo("Replication state unknown: broker-a not reached");
        assertThat(node(g, "broker-a").tone()).isEqualTo(TopologyTone.WARN);
        assertThat(g.strip().tone()).isEqualTo(TopologyTone.WARN);
    }

    @Test
    void withThePrimaryDownNothingClaimsTheReplicationIsInSync() {
        // The backup's last ReplicaSync says true, but the primary it follows is not read now.
        TopologyGraphView g = graph("NONE", false, Ep.primary().error("connection refused"), Ep.backup());

        assertThat(g.edges()).singleElement().satisfies(edge -> {
            assertThat(edge.tone()).isEqualTo(TopologyTone.UNKNOWN);
            assertThat(edge.words()).isEqualTo("Replication state unknown: broker-a not reached");
            assertThat(edge.broken()).isFalse();
        });
        assertThat(g.groups().getFirst().words()).doesNotContain("in sync");
        assertThat(g.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        TopologyNode backup = node(g, "broker-b");
        assertThat(fact(backup, "pair"))
                .isEqualTo("paired with broker-a, replication state unknown (broker-a not reached)");
        assertThat(fact(backup, "liveness")).isEqualTo("Standby, replication state unknown: broker-a not reached");
        assertThat(backup.mark()).isEqualTo(TopologyMark.STANDBY);
    }

    @Test
    void withTheBackupDownTheReplicationIsNotClaimedEitherAndThePrimaryStillServes() {
        TopologyGraphView g = graph("NONE", false, Ep.primary(), Ep.backup().error("connection refused"));

        assertThat(g.edges().getFirst().tone()).isEqualTo(TopologyTone.UNKNOWN);
        assertThat(g.edges().getFirst().words()).isEqualTo("Replication state unknown: broker-b not reached");
        assertThat(g.groups().getFirst().tone()).isEqualTo(TopologyTone.WARN);
        assertThat(g.groups().getFirst().words()).isEqualTo("Replication state unknown: broker-b not reached");
        assertThat(fact(node(g, "broker-a"), "pair")).doesNotContain("in sync");
    }

    @Test
    void withBothDownThePairIsDangerAndSaysNothingOfReplication() {
        TopologyGraphView g = graph(
                "NONE",
                false,
                Ep.primary().error("connection refused"),
                Ep.backup().error("connection refused"));

        assertThat(g.groups().getFirst().tone()).isEqualTo(TopologyTone.DANGER);
        assertThat(g.groups().getFirst().words())
                .isEqualTo("No node is serving; replication state unknown: broker-a not reached, broker-b not reached");
        assertThat(g.edges().getFirst().tone()).isEqualTo(TopologyTone.UNKNOWN);
    }

    @Test
    void aStoppedOrUnpolledMemberIsNamedForWhatItIs() {
        TopologyGraphView stopped =
                graph("NONE", false, Ep.primary().state("STOPPED").passive(null), Ep.backup());
        TopologyGraphView unpolled =
                graph("NONE", false, Ep.primary(), Ep.backup().unmanaged());

        assertThat(stopped.groups().getFirst().words()).contains("broker-a stopped");
        assertThat(unpolled.groups().getFirst().words()).contains("broker-b not polled");
        assertThat(unpolled.edges().getFirst().tone()).isEqualTo(TopologyTone.UNKNOWN);
    }

    @Test
    void whenEveryoneAnswersAndTheBackupIsInSyncThePairSaysSoAndIsOk() {
        TopologyGraphView g = graph("NONE", false, Ep.primary(), Ep.backup());

        assertThat(g.edges().getFirst().words()).isEqualTo("Replicating, in sync");
        assertThat(g.edges().getFirst().tone()).isEqualTo(TopologyTone.OK);
        assertThat(g.groups().getFirst().tone()).isEqualTo(TopologyTone.OK);
        assertThat(fact(node(g, "broker-b"), "pair")).isEqualTo("paired with broker-a, in sync");
    }

    @Test
    void aBackupBehindWhileBothAnswerIsStillReportedBehind() {
        TopologyGraphView g = graph("NONE", true, Ep.primary(), Ep.backup().passive(false));

        assertThat(g.groups().getFirst().words()).isEqualTo("Replication is behind");
        assertThat(g.edges().getFirst().tone()).isEqualTo(TopologyTone.WARN);
    }

    @Test
    void aClusterWhereFourOfSixNodesAnswerIsNeverHealthy() {
        List<LogicalNodeView> pairs = List.of(
                new LogicalNodeView(
                        "A",
                        "NONE",
                        false,
                        List.of(
                                Ep.primary().named("a1").view(),
                                Ep.backup().named("a2").view())),
                new LogicalNodeView(
                        "B",
                        "NONE",
                        false,
                        List.of(
                                Ep.primary().named("b1").view(),
                                Ep.backup().named("b2").view())),
                new LogicalNodeView(
                        "C",
                        "NONE",
                        false,
                        List.of(
                                Ep.primary()
                                        .named("c1")
                                        .error("connection refused")
                                        .view(),
                                Ep.backup()
                                        .named("c2")
                                        .error("connection refused")
                                        .view())));

        TopologyGraphView graph = ArtemisTopologyGraph.build(new TopologyView(UUID.randomUUID(), pairs), SEEN);

        assertThat(graph.strip().answered()).isEqualTo(4);
        assertThat(graph.strip().total()).isEqualTo(6);
        assertThat(graph.complete()).isFalse();
        assertThat(graph.incompleteReason()).isEqualTo("4 of 6 nodes answered.");
        assertThat(graph.strip().tone()).isNotEqualTo(TopologyTone.OK);
    }

    @Test
    void aStandbyBackupHasNoMemoryDiskOrConnectionFiguresAndAServingNodeKeepsThem() {
        Ep primary = Ep.primary();
        Ep backup = Ep.backup();
        TopologyView view = new TopologyView(
                UUID.randomUUID(),
                List.of(new LogicalNodeView("NID", "NONE", false, List.of(primary.view(), backup.view()))));
        Attributes zeros = Attributes.builder()
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(0))
                .put(MetricKeys.NODE_DISK_USAGE, MetricValue.exact(0))
                .put(MetricKeys.NODE_CONNECTION_COUNT, MetricValue.exact(0))
                .put(MetricKeys.NODE_UPTIME, MetricValue.exact(60))
                .build();
        Attributes serving = Attributes.builder()
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(100))
                .put(MetricKeys.NODE_UPTIME, MetricValue.exact(60))
                .build();

        TopologyGraphView graph = ArtemisTopologyGraph.build(
                view,
                SEEN,
                Map.of(
                        primary.view().id().toString(),
                        serving,
                        backup.view().id().toString(),
                        zeros));

        TopologyNode standby = node(graph, "broker-b");
        for (int i : new int[] {0, 1, 3}) {
            assertThat(standby.measures().get(i).value()).isNull();
            assertThat(standby.measures().get(i).reason()).isEqualTo("Standby: not serving");
        }
        assertThat(standby.measures().get(4).value()).isEqualTo(60.0);
        assertThat(node(graph, "broker-a").measures().get(0).value()).isEqualTo(100.0);
    }

    @Test
    void theSignatureIgnoresLoadUptimeAndLastSeenAndMovesOnARealChange() {
        Ep primary = Ep.primary();
        Ep backup = Ep.backup();
        TopologyView view = new TopologyView(
                UUID.randomUUID(),
                List.of(new LogicalNodeView("NID", "NONE", false, List.of(primary.view(), backup.view()))));
        Map<String, Attributes> light = Map.of(
                primary.view().id().toString(),
                Attributes.builder()
                        .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(1))
                        .put(MetricKeys.NODE_UPTIME, MetricValue.exact(60))
                        .build());
        Map<String, Attributes> heavy = Map.of(
                primary.view().id().toString(),
                Attributes.builder()
                        .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(900))
                        .put(MetricKeys.NODE_UPTIME, MetricValue.exact(99_999))
                        .build());

        String before = ArtemisTopologyGraph.build(view, SEEN, light).signature();

        assertThat(ArtemisTopologyGraph.build(view, SEEN.plusSeconds(3600), heavy)
                        .signature())
                .isEqualTo(before);
        assertThat(graph("NONE", false, primary.error("refused"), backup).signature())
                .isNotEqualTo(before);
    }

    @Test
    void theSignatureMovesWithAStateAndNotWithTheClock() {
        TopologyGraphView a = graph("NONE", false, Ep.primary(), Ep.backup());
        TopologyGraphView again = ArtemisTopologyGraph.build(
                new TopologyView(
                        UUID.randomUUID(),
                        List.of(new LogicalNodeView(
                                "NID",
                                "NONE",
                                false,
                                List.of(Ep.primary().view(), Ep.backup().view())))),
                SEEN.plusSeconds(60));
        TopologyGraphView down = graph("NONE", false, Ep.primary().error("refused"), Ep.backup());
        assertThat(again.signature()).isEqualTo(a.signature());
        assertThat(down.signature()).isNotEqualTo(a.signature());
    }
}
