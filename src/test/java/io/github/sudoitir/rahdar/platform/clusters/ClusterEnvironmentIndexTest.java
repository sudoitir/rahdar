package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.security.ClusterSource;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.EnvironmentRepository;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

/** The names of the environments clusters live in, read in one query for the ids asked about. */
class ClusterEnvironmentIndexTest {

    private final EnvironmentRepository environments = mock(EnvironmentRepository.class);
    private final ClusterEnvironmentIndex index =
            new ClusterEnvironmentIndex(mock(ClusterRepository.class), environments, mock(RahdarBus.class), others());

    private static ObjectProvider<ClusterSource> others() {
        return new StaticListableBeanFactory().getBeanProvider(ClusterSource.class);
    }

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

    /** Else those with a grant on the environment it left would keep reaching it. */
    @Test
    void whatWasReadBeforeAChangeIsNotKeptAfterIt() {
        UUID cluster = UUID.randomUUID();
        UUID from = UUID.randomUUID();
        UUID to = UUID.randomUUID();
        AtomicReference<ClusterEnvironmentIndex> subject = new AtomicReference<>();
        AtomicInteger reads = new AtomicInteger();
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("source", new ClusterSource() {
            @Override
            public List<Known> clusters() {
                if (reads.incrementAndGet() > 1) {
                    return List.of(new Known(cluster, to));
                }
                subject.get().invalidate(); // it is moved right after this read
                return List.of(new Known(cluster, from));
            }

            @Override
            public String name(UUID clusterId) {
                return null;
            }
        });
        subject.set(new ClusterEnvironmentIndex(
                mock(ClusterRepository.class),
                environments,
                mock(RahdarBus.class),
                beans.getBeanProvider(ClusterSource.class)));

        subject.get().environmentOf(cluster);
        assertThat(subject.get().environmentOf(cluster)).isEqualTo(to);
        subject.get().environmentOf(cluster);
        assertThat(reads).hasValue(2);
    }

    @Test
    void noIdsAreNotAQuery() {
        assertThat(index.environmentNames(Set.of())).isEmpty();

        verify(environments, never()).findAllById(any());
    }
}
