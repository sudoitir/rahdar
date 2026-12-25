package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.platform.broker.BrokerNotifications;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerNodeRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

/** A cluster of a system nobody here can judge is unknown, and the other clusters are still listed. */
@ExtendWith(MockitoExtension.class)
class ClusterServiceUnjudgedTest {

    @Mock
    ClusterRepository clusters;

    @Mock
    BrokerNodeRepository nodes;

    @Mock
    HaStateEvaluator evaluator;

    @Mock
    ClusterKinds clusterKinds;

    @Mock(answer = Answers.RETURNS_DEEP_STUBS)
    ClusterFeatureService featureService;

    @Mock
    BrokerNotifications coreSubscriptions;

    @Mock
    BrokerNodeMapper nodeMapper;

    @Spy
    List<ClusterHealthEvaluator> healthEvaluators = new ArrayList<>();

    @InjectMocks
    ClusterService service;

    @Test
    void itDoesNotTakeTheListWithIt() {
        ClusterEntity cluster = mock(ClusterEntity.class);
        when(cluster.getId()).thenReturn(UUID.randomUUID());
        when(clusters.findAllByOrderByNameAsc()).thenReturn(List.of(cluster));
        when(clusterKinds.systemId(any())).thenReturn("mqtt");

        assertThat(service.list()).singleElement().satisfies(c -> {
            assertThat(c.health()).isEqualTo(ClusterHealth.Level.UNKNOWN);
            assertThat(c.toString()).contains("cannot judge the health of a mqtt cluster");
        });
    }
}
