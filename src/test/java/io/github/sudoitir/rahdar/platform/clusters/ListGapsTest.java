package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.openbroker.model.ResourceClass;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.ListGap;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException.Kind;
import io.github.sudoitir.rahdar.platform.broker.ListVisibility.Hidden;
import io.github.sudoitir.rahdar.platform.broker.ManagementUrlProblem;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** What a list says about being short, to whom, and when it says nothing (ADR-0303). */
class ListGapsTest {

    private static final UUID CLUSTER = UUID.randomUUID();
    private static final ListGap TOPICS =
            new ListGap(false, "Shows only some topics", "Describe on every topic", "cmd");
    private static final ListGap SILENT =
            ListGaps.unread("broker-2", BrokerConnectionException.of(Kind.UNREACHABLE), "queues");

    private final ClusterFeatureStore store = mock(ClusterFeatureStore.class);
    private final ClusterAccessGuard access = mock(ClusterAccessGuard.class);
    private final ListGaps gaps = new ListGaps(store, access);

    private void mayReadTheCluster(boolean may) {
        when(access.holds(CLUSTER, Permissions.CLUSTER_READ)).thenReturn(may);
    }

    @Test
    void aListCarriesWhatIsStoredForItAndWhatTheReadSaw() {
        mayReadTheCluster(true);
        when(store.gaps(CLUSTER)).thenReturn(List.of(new Hidden(List.of("DESTINATION", "SUBSCRIPTION"), TOPICS)));

        assertThat(gaps.of(CLUSTER, "DESTINATION", List.of(SILENT, SILENT))).containsExactly(SILENT, TOPICS);
        assertThat(gaps.of(CLUSTER, "CONSUMER")).isEmpty();
        assertThat(gaps.any(CLUSTER, "SUBSCRIPTION")).isTrue();
        assertThat(gaps.any(CLUSTER, "CONSUMER")).isFalse();
    }

    @Test
    void aCallerWhoMayNotReadTheClusterLearnsOnlyThatTheListMayBeShort() {
        mayReadTheCluster(false);
        when(store.gaps(CLUSTER)).thenReturn(List.of(new Hidden(List.of("DESTINATION"), TOPICS)));

        assertThat(gaps.of(CLUSTER, "DESTINATION", List.of(SILENT)))
                .singleElement()
                .satisfies(gap -> {
                    assertThat(gap.certain()).isTrue();
                    assertThat(gap.reason()).doesNotContain("broker-2").contains("may be incomplete");
                    assertThat(gap.grant()).isNull();
                    assertThat(gap.snippet()).isNull();
                });
        assertThat(gaps.of(CLUSTER, "CONSUMER")).isEmpty();
    }

    @Test
    void severalClustersAreToldTogetherAndEachAsTheCallerMaySeeIt() {
        UUID other = UUID.randomUUID();
        mayReadTheCluster(true);
        when(store.gaps(Set.of(CLUSTER, other)))
                .thenReturn(Map.of(other, List.of(new Hidden(List.of("SUBSCRIPTION"), TOPICS))));

        Map<UUID, List<ListGap>> told = gaps.of(Map.of(CLUSTER, List.of(SILENT), other, List.of()), "SUBSCRIPTION");

        assertThat(told.get(CLUSTER)).containsExactly(SILENT);
        assertThat(told.get(other))
                .singleElement()
                .satisfies(gap -> assertThat(gap.reason()).contains("may be incomplete"));
    }

    @Test
    void aNodeThatFailedIsNamedWithWhatIsMissing() {
        assertThat(SILENT).isEqualTo(ListGap.missing("broker-2 did not answer. Its queues are missing."));
        ListGap refused =
                ListGaps.unread("broker-2", BrokerConnectionException.of(Kind.CREDENTIALS_REJECTED), "queues");
        assertThat(refused.certain()).isTrue();
        assertThat(refused.reason()).isEqualTo("broker-2 refused this account. Its queues are missing.");
        assertThat(refused.grant()).contains("broker-2");
    }

    private static ClusterNode node(String name, String nodeId, String url, Boolean active, String designation) {
        ClusterNode n = mock(ClusterNode.class);
        when(n.getName()).thenReturn(name);
        when(n.getNativeNodeId()).thenReturn(nodeId);
        when(n.getManagementUrl()).thenReturn(url);
        when(n.getActive()).thenReturn(active);
        when(n.getHaDesignation()).thenReturn(designation);
        when(n.getUrlProblem()).thenReturn(url == null ? ManagementUrlProblem.NO_PATTERN : null);
        return n;
    }

    @Test
    void aNodeWithoutAManagementAddressIsMissing() {
        List<ClusterNode> nodes =
                List.of(node("a", "1", "http://a", true, "PRIMARY"), node("b", "2", null, null, "PRIMARY"));

        assertThat(ListGaps.unmanaged(nodes, "queues"))
                .containsExactly(ListGap.missing("b has no management address. Its queues are missing."));
    }

    @Test
    void aBackupAPartnerInItsPlaceAndANodeNotYetTriedLeaveNothingOut() {
        ClusterNode untried = node("d", "4", null, null, "PRIMARY");
        when(untried.getUrlProblem()).thenReturn(null);
        List<ClusterNode> nodes = List.of(
                node("a", "1", "http://a", true, "PRIMARY"),
                node("a-backup", "1", null, null, "BACKUP"),
                node("b", "2", null, null, "PRIMARY"),
                node("b-backup", "2", "http://b", true, "BACKUP"),
                node("c", "3", null, false, "PRIMARY"),
                untried);

        assertThat(ListGaps.unmanaged(nodes, "queues")).isEmpty();
    }

    @Test
    void aPartnerThatOnlyStandsByDoesNotStandInForTheNode() {
        List<ClusterNode> nodes =
                List.of(node("b", "2", null, null, "PRIMARY"), node("b-backup", "2", "http://b", false, "BACKUP"));

        assertThat(ListGaps.unmanaged(nodes, "queues")).hasSize(1);
    }

    private static ClusterNode failed(ClusterNode node, Kind kind) {
        when(node.getLastError()).thenReturn("failed");
        when(node.getLastErrorKind()).thenReturn(kind);
        return node;
    }

    @Test
    void aNodeThatNeverAnsweredIsMissingAndOneThatDidMayBeShort() {
        List<ClusterNode> nodes = List.of(
                node("a", "1", "http://a", true, "PRIMARY"),
                failed(node("b", "2", "http://b", null, "PRIMARY"), Kind.UNREACHABLE),
                failed(node("c", null, "http://c", null, "NONE"), Kind.CREDENTIALS_REJECTED),
                failed(node("d", "4", "http://d", true, "PRIMARY"), Kind.UNREACHABLE),
                failed(node("e", "5", "http://e", true, "BACKUP"), null));

        assertThat(ListGaps.unanswered(nodes, "queues"))
                .containsExactly(
                        ListGap.missing("b did not answer. Its queues are missing."),
                        new ListGap(
                                true,
                                "c refused this account. Its queues are missing.",
                                "The same rights on c as on the other nodes",
                                null),
                        new ListGap(
                                false, "d did not answer. Its queues created since then may be missing.", null, null),
                        new ListGap(
                                false,
                                "e could not be read. Its queues created since then may be missing.",
                                null,
                                null));
    }

    @Test
    void aFailedNodeThatNothingIsReadFromLeavesNothingOut() {
        List<ClusterNode> nodes = List.of(
                node("a", "1", "http://a", true, "PRIMARY"),
                failed(node("a-backup", "1", "http://a2", null, "BACKUP"), Kind.UNREACHABLE),
                failed(node("b", "2", "http://b", true, "PRIMARY"), Kind.UNREACHABLE),
                node("b-backup", "2", "http://b2", true, "BACKUP"),
                failed(node("c", "3", "http://c", false, "PRIMARY"), Kind.UNREACHABLE),
                failed(node("lone-backup", "4", "http://d", null, "BACKUP"), Kind.UNREACHABLE));

        assertThat(ListGaps.unanswered(nodes, "queues")).isEmpty();
    }

    @Test
    void aPartnerThatFailedTooDoesNotServeInItsPlace() {
        List<ClusterNode> nodes = List.of(
                failed(node("b", "2", "http://b", null, "PRIMARY"), Kind.UNREACHABLE),
                failed(node("b-backup", "2", "http://b2", true, "BACKUP"), Kind.UNREACHABLE));

        assertThat(ListGaps.unanswered(nodes, "queues")).hasSize(2);
    }

    @Test
    void aSystemReadAsOneHasNoNodeToMiss() {
        List<ClusterNode> nodes = List.of(node("a", "1", null, true, "NONE"), node("b", "2", null, true, "NONE"));

        assertThat(ListGaps.unmanaged(nodes, "queues")).isEmpty();
    }

    @Test
    void aCompleteListLooksAsItDidAndMappingItsRowsKeepsItsGaps() {
        JsonMapper json = JsonMapper.builder().build();
        PagedView<Integer> page = PagedView.whole(List.of(1));
        CursorPage<Integer> cursor = CursorPage.of(List.of(1), 1, null);

        assertThat(json.writeValueAsString(page)).doesNotContain("gaps");
        assertThat(json.writeValueAsString(cursor)).doesNotContain("gaps");
        assertThat(page.withGaps(List.of(SILENT)).map(String::valueOf).gaps()).containsExactly(SILENT);
        assertThat(cursor.withGaps(List.of(SILENT)).map(String::valueOf).gaps()).containsExactly(SILENT);
        assertThat(json.writeValueAsString(page.withGaps(List.of(SILENT)))).contains("\"gaps\":[{\"certain\":true");
    }

    @Test
    void theRowsAreCalledWhatTheClusterCallsThem() {
        assertThat(ListGaps.words(List.of(), ResourceClass.CONSUMER)).isEqualTo("consumers");
    }
}
