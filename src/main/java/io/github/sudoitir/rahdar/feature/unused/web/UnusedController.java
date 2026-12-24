package io.github.sudoitir.rahdar.feature.unused.web;

import io.github.sudoitir.rahdar.feature.unused.UnusedService;
import io.github.sudoitir.rahdar.feature.unused.web.UnusedViews.UnusedView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The topics and queues of a cluster that nothing uses. */
@RestController
@RequestMapping("/clusters/{clusterId}/unused")
@RequiredArgsConstructor
public class UnusedController {

    private final UnusedService unused;

    @GetMapping
    public UnusedView unusedResources(@PathVariable UUID clusterId) {
        return unused.view(clusterId);
    }
}
