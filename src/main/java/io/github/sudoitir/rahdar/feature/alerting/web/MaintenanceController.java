package io.github.sudoitir.rahdar.feature.alerting.web;

import io.github.sudoitir.rahdar.feature.alerting.MaintenanceWindows;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.MaintenanceRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.MaintenanceView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Planned work on a cluster, during which its alerts are recorded and not sent. */
@RestController
@RequestMapping("/clusters/{clusterId}/maintenance")
@RequiredArgsConstructor
public class MaintenanceController {

    private final MaintenanceWindows windows;

    /** The windows that are open or planned, and those that ended in the last week. */
    @GetMapping
    public PagedView<MaintenanceView> list(
            @PathVariable UUID clusterId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(windows.list(clusterId), null);
    }

    @PostMapping
    @HeldResponse
    @ResponseStatus(HttpStatus.CREATED)
    public MaintenanceView start(@PathVariable UUID clusterId, @Valid @RequestBody MaintenanceRequest request) {
        return windows.start(clusterId, request);
    }

    /** Ends a window now; alerts that still fire are sent within a minute. */
    @DeleteMapping("/{windowId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void end(@PathVariable UUID clusterId, @PathVariable UUID windowId) {
        windows.end(clusterId, windowId);
    }
}
