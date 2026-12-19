package io.github.sudoitir.rahdar.feature.overview.web;

import io.github.sudoitir.rahdar.feature.overview.ClusterOverviewService;
import io.github.sudoitir.rahdar.feature.overview.web.OverviewViews.ClusterOverviewView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A cluster's Overview (ADR-0271). Needs {@code cluster:read} on the cluster. */
@RestController
@RequestMapping("/clusters/{clusterId}/overview")
@RequiredArgsConstructor
public class ClusterOverviewController {

    private final ClusterOverviewService overview;

    /** One bounded read; never cached, since it says what is wrong now. */
    @GetMapping
    public ResponseEntity<ClusterOverviewView> overview(@PathVariable UUID clusterId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(overview.overview(clusterId));
    }
}
