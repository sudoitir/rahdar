package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.platform.clusters.ClusterSignalSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * A cluster's alerts on its Overview: what fires now as attention, and what fired and resolved as activity. Both go
 * through {@link AlertService}, so the caller sees only the alerts they may read; without {@code alert:read} the source
 * is withheld, with no item and no count.
 */
@Component
@RequiredArgsConstructor
class AlertClusterSignals implements ClusterSignalSource {

    private static final String WITHHELD = "Alerts need alert:read on this cluster.";

    private final AlertService alerts;
    private final ClusterAccessGuard access;

    @Override
    public String id() {
        return "alerts";
    }

    @Override
    public String label() {
        return "Alerts";
    }

    @Override
    public SignalRead attention(UUID clusterId, int limit) {
        if (!access.holds(clusterId, AlertPermissions.ALERT_READ)) {
            return SignalRead.withheld(WITHHELD, AlertPermissions.ALERT_READ);
        }
        List<ClusterSignal> all = alerts.firingNow(clusterId).stream()
                .filter(f -> clusterId.equals(f.clusterId()))
                .sorted(Comparator.comparing((AlertFiringView f) -> severity(f.severity()))
                        .thenComparing(AlertFiringView::startedAt))
                .map(f -> new ClusterSignal(
                        String.valueOf(f.seq()),
                        "alert",
                        severity(f.severity()),
                        subject(f),
                        f.value() == null ? "Firing" : "Firing, value " + trimmed(f.value()),
                        f.startedAt(),
                        true,
                        "alerts"))
                .toList();
        return SignalRead.ok(all.stream().limit(limit).toList(), Math.max(0, all.size() - limit));
    }

    @Override
    public SignalRead activity(UUID clusterId, int limit) {
        if (!access.holds(clusterId, AlertPermissions.ALERT_READ)) {
            return SignalRead.withheld(WITHHELD, AlertPermissions.ALERT_READ);
        }
        List<ClusterSignal> events = new ArrayList<>();
        for (AlertFiringView f :
                alerts.history(clusterId, ResourceQuery.ofPage(1, limit), null).data()) {
            if (!clusterId.equals(f.clusterId())) {
                continue;
            }
            events.add(new ClusterSignal(
                    f.seq() + ":fired",
                    "alert-fired",
                    severity(f.severity()),
                    subject(f),
                    subject(f) + " fired",
                    f.startedAt(),
                    true,
                    "alerts"));
            if (f.resolvedAt() != null) {
                events.add(new ClusterSignal(
                        f.seq() + ":resolved",
                        "alert-resolved",
                        SignalSeverity.INFO,
                        subject(f),
                        subject(f) + " resolved",
                        f.resolvedAt(),
                        true,
                        "alerts"));
            }
        }
        events.sort(Comparator.comparing(ClusterSignal::at).reversed());
        return SignalRead.ok(events.stream().limit(limit).toList(), 0);
    }

    private static String subject(AlertFiringView f) {
        return f.subjectKey() == null || f.subjectKey().isBlank()
                ? f.ruleName()
                : f.ruleName() + " · " + f.subjectKey();
    }

    private static SignalSeverity severity(String severity) {
        return switch (severity == null ? "" : severity.toUpperCase()) {
            case "CRITICAL" -> SignalSeverity.CRITICAL;
            case "WARNING" -> SignalSeverity.WARNING;
            default -> SignalSeverity.INFO;
        };
    }

    private static String trimmed(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
    }
}
