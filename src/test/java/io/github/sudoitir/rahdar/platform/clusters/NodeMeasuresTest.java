package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.MetricKeys;
import io.github.sudoitir.openbroker.model.MetricValue;
import io.github.sudoitir.rahdar.platform.clusters.NodeMeasures.DiskStyle;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyLimitKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasure;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMeasureKey;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyUnit;
import java.util.List;
import org.junit.jupiter.api.Test;

class NodeMeasuresTest {

    private static TopologyMeasure of(List<TopologyMeasure> measures, TopologyMeasureKey key) {
        return measures.stream().filter(m -> m.key() == key).findFirst().orElseThrow();
    }

    @Test
    void measuresComeInOrderOfImportance() {
        assertThat(NodeMeasures.of(Attributes.empty(), "x", DiskStyle.USED_RATIO).stream()
                        .map(TopologyMeasure::key))
                .containsExactly(
                        TopologyMeasureKey.MEMORY,
                        TopologyMeasureKey.DISK,
                        TopologyMeasureKey.FDS,
                        TopologyMeasureKey.CONNECTIONS,
                        TopologyMeasureKey.UPTIME);
    }

    @Test
    void anUnreportedFigureIsNullNeverZero() {
        List<TopologyMeasure> measures = NodeMeasures.of(Attributes.empty(), "Node not reached", DiskStyle.USED_RATIO);
        assertThat(measures).allSatisfy(m -> {
            assertThat(m.value()).isNull();
            assertThat(m.reason())
                    .as("a figure simply not reported needs no reason")
                    .isNull();
        });
    }

    @Test
    void aNodeThatWasNotReachedSaysSo() {
        assertThat(NodeMeasures.of(null, "Node not reached", DiskStyle.USED_RATIO))
                .allSatisfy(m -> {
                    assertThat(m.value()).isNull();
                    assertThat(m.reason()).isEqualTo("Node not reached");
                });
    }

    @Test
    void reportedFiguresCarryTheirLimits() {
        Attributes load = Attributes.builder()
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(100))
                .put(MetricKeys.NODE_MEMORY_LIMIT, MetricValue.exact(400))
                .put(MetricKeys.NODE_DISK_USAGE, MetricValue.exact(0.25))
                .put(MetricKeys.NODE_DISK_USAGE_LIMIT, MetricValue.exact(0.9))
                .put(MetricKeys.NODE_FILE_DESCRIPTORS_USED, MetricValue.exact(12))
                .put(MetricKeys.NODE_FILE_DESCRIPTORS_LIMIT, MetricValue.exact(1024))
                .put(MetricKeys.NODE_CONNECTION_COUNT, MetricValue.exact(0))
                .put(MetricKeys.NODE_UPTIME, MetricValue.exact(3600))
                .build();
        List<TopologyMeasure> measures = NodeMeasures.of(load, "x", DiskStyle.USED_RATIO);
        assertThat(of(measures, TopologyMeasureKey.MEMORY).value()).isEqualTo(100.0);
        assertThat(of(measures, TopologyMeasureKey.MEMORY).limit()).isEqualTo(400.0);
        assertThat(of(measures, TopologyMeasureKey.DISK).unit()).isEqualTo(TopologyUnit.RATIO);
        assertThat(of(measures, TopologyMeasureKey.DISK).limit()).isEqualTo(0.9);
        assertThat(measures)
                .filteredOn(m -> m.key() != TopologyMeasureKey.DISK || m.unit() == TopologyUnit.RATIO)
                .allMatch(m -> m.limitKind() == TopologyLimitKind.CEILING);
        assertThat(of(measures, TopologyMeasureKey.FDS).limit()).isEqualTo(1024.0);
        // A reported zero is a real zero, not a missing figure.
        assertThat(of(measures, TopologyMeasureKey.CONNECTIONS).value()).isEqualTo(0.0);
        assertThat(of(measures, TopologyMeasureKey.CONNECTIONS).reason()).isNull();
        assertThat(of(measures, TopologyMeasureKey.UPTIME).unit()).isEqualTo(TopologyUnit.SECONDS);
    }

    @Test
    void aDiskReportedAsBytesFreeKeepsItsOwnUnit() {
        Attributes load = Attributes.builder()
                .put(MetricKeys.NODE_DISK_FREE, MetricValue.exact(5_000))
                .put(MetricKeys.NODE_DISK_FREE_LIMIT, MetricValue.exact(1_000))
                .build();
        TopologyMeasure disk = of(NodeMeasures.of(load, "x", DiskStyle.USED_RATIO), TopologyMeasureKey.DISK);
        assertThat(disk.unit()).isEqualTo(TopologyUnit.BYTES);
        assertThat(disk.label()).isEqualTo("Disk free");
        assertThat(disk.limit()).isEqualTo(1000.0);
        // Bad when free space falls below the minimum.
        assertThat(disk.limitKind()).isEqualTo(TopologyLimitKind.FLOOR);
    }

    @Test
    void aZeroLimitIsNoLimit() {
        Attributes load = Attributes.builder()
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(100))
                .put(MetricKeys.NODE_MEMORY_LIMIT, MetricValue.exact(-1))
                .build();
        assertThat(of(NodeMeasures.of(load, "x", DiskStyle.USED_RATIO), TopologyMeasureKey.MEMORY)
                        .limit())
                .isNull();
    }

    @Test
    void aSystemThatReportsDiskFreeSaysSoWhetherTheNodeIsUpOrDown() {
        TopologyMeasure down =
                of(NodeMeasures.of(null, "Node not reached", DiskStyle.FREE_BYTES), TopologyMeasureKey.DISK);
        TopologyMeasure unreported =
                of(NodeMeasures.of(Attributes.empty(), "x", DiskStyle.FREE_BYTES), TopologyMeasureKey.DISK);
        Attributes load = Attributes.builder()
                .put(MetricKeys.NODE_DISK_FREE, MetricValue.exact(5_000))
                .build();
        TopologyMeasure live = of(NodeMeasures.of(load, "x", DiskStyle.FREE_BYTES), TopologyMeasureKey.DISK);

        for (TopologyMeasure disk : List.of(down, unreported, live)) {
            assertThat(disk.label()).isEqualTo("Disk free");
            assertThat(disk.unit()).isEqualTo(TopologyUnit.BYTES);
            assertThat(disk.limitKind()).isEqualTo(TopologyLimitKind.FLOOR);
        }
        assertThat(down.value()).isNull();
        assertThat(down.reason()).isEqualTo("Node not reached");
    }

    @Test
    void aNodeThatIsNotServingHasNoMemoryDiskOrConnectionFiguresButKeepsItsUptime() {
        Attributes zeros = Attributes.builder()
                .put(MetricKeys.NODE_MEMORY_USED, MetricValue.exact(0))
                .put(MetricKeys.NODE_DISK_USAGE, MetricValue.exact(0))
                .put(MetricKeys.NODE_CONNECTION_COUNT, MetricValue.exact(0))
                .put(MetricKeys.NODE_UPTIME, MetricValue.exact(60))
                .build();

        List<TopologyMeasure> measures =
                NodeMeasures.notServing(NodeMeasures.of(zeros, "x", DiskStyle.USED_RATIO), "Standby: not serving");

        for (TopologyMeasureKey key :
                List.of(TopologyMeasureKey.MEMORY, TopologyMeasureKey.DISK, TopologyMeasureKey.CONNECTIONS)) {
            assertThat(of(measures, key).value()).isNull();
            assertThat(of(measures, key).reason()).isEqualTo("Standby: not serving");
        }
        assertThat(of(measures, TopologyMeasureKey.UPTIME).value()).isEqualTo(60.0);
    }
}
