package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The names of the environments clusters live in, read in one query for the ids asked about. */
class ClusterEnvironmentIndexTest {

    private final EnvironmentRepository environments = mock(EnvironmentRepository.class);
    private final ClusterEnvironmentIndex index =
            new ClusterEnvironmentIndex(mock(ClusterRepository.class), environments, mock(RahdarBus.class));

    private static EnvironmentEntity environment(UUID id, String name) {
        EnvironmentEntity entity = new EnvironmentEntity(name, null, 0);
        entity.setId(id);
        return entity;
    }

    @Test
    void environmentNamesAreReadForTheGivenIdsOnly() {
        UUID prod = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        when(environments.findAllById(Set.of(prod, missing))).thenReturn(List.of(environment(prod, "prod")));

        assertThat(index.environmentNames(Set.of(prod, missing))).isEqualTo(Map.of(prod, "prod"));
    }

    @Test
    void noIdsAreNotAQuery() {
        assertThat(index.environmentNames(Set.of())).isEmpty();

        verify(environments, never()).findAllById(any());
    }
}
