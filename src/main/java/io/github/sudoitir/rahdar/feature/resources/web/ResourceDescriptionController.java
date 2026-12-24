package io.github.sudoitir.rahdar.feature.resources.web;

import io.github.sudoitir.rahdar.feature.resources.ResourceDescriptionService;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.DescriptionRequest;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.DescriptionView;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What a destination or a subscription is for, in its people's words. */
@RestController
@RequestMapping("/clusters/{clusterId}/resources/{kind}/{path}/description")
@RequiredArgsConstructor
public class ResourceDescriptionController {

    private final ResourceDescriptionService descriptions;

    @GetMapping
    public DescriptionView read(@PathVariable UUID clusterId, @PathVariable String kind, @PathVariable String path) {
        return descriptions.read(clusterId, kind, path);
    }

    /** Replaces the whole description; an empty one removes it. */
    @PutMapping
    public DescriptionView describe(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @Valid @RequestBody DescriptionRequest request) {
        return descriptions.describe(clusterId, kind, path, request);
    }
}
