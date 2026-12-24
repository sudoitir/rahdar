package io.github.sudoitir.rahdar.feature.alerting.web;

import io.github.sudoitir.rahdar.feature.alerting.AlertService;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertFiringView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertWeekView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.ClusterFiringCountView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Open firings across clusters, and their counts for the app shell's firing badge (alerting spec). */
@RestController
@RequestMapping("/alerts")
@RequiredArgsConstructor
public class AlertSummaryController {

    private final AlertService alerts;

    @GetMapping("/firing")
    public PagedView<AlertFiringView> firing(
            @RequestParam(required = false) UUID cluster,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(alerts.firingAcrossClusters(cluster), null);
    }

    /** The last seven days of alerts beside the seven before. */
    @GetMapping("/week")
    public AlertWeekView week() {
        return alerts.week();
    }

    @GetMapping("/firing/counts")
    public PagedView<ClusterFiringCountView> counts(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(alerts.firingCounts(), null);
    }
}
