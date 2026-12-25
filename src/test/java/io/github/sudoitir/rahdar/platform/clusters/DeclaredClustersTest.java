package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.platform.clusters.ClusterFile.Entry;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

class DeclaredClustersTest {

    @Test
    void whyAClusterIsNotAppliedIsLoggedWithoutTheAccountInAnAddress() {
        ClusterFile file = mock(ClusterFile.class);
        when(file.read(any())).thenReturn(List.of(new Entry("eu", null, null, "digest", null)));
        DeclaredClusterStore store = mock(DeclaredClusterStore.class);
        when(store.applied()).thenReturn(Map.of());
        OperatorHandoff operators = mock(OperatorHandoff.class);
        doThrow(new IllegalStateException("No answer from http://ops:example@broker:8161"))
                .when(operators)
                .runAsSystem(any(Runnable.class));
        DeclaredClusters declared = new DeclaredClusters(
                new ClusterFileProperties("/clusters.yaml"),
                file,
                store,
                mock(ClusterService.class),
                mock(ClusterRepository.class),
                mock(EnvironmentService.class),
                operators,
                Clock.systemUTC());

        Logger logger = (Logger) LoggerFactory.getLogger(DeclaredClusters.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        logger.addAppender(events);
        try {
            declared.apply();
        } finally {
            logger.detachAppender(events);
        }

        assertThat(events.list)
                .singleElement()
                .extracting(ILoggingEvent::getFormattedMessage)
                .asString()
                .contains("eu", "broker:8161")
                .doesNotContain("example");
    }
}
