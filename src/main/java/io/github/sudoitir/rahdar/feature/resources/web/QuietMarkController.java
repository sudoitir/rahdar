package io.github.sudoitir.rahdar.feature.resources.web;

import io.github.sudoitir.rahdar.feature.resources.QuietMarkService;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkRequest;
import io.github.sudoitir.rahdar.feature.resources.web.ResourceViews.QuietMarkView;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** How many messages may wait on one subscription without consumers (ADR-0299). The lists of subscriptions show it. */
@RestController
@RequestMapping("/clusters/{clusterId}/subscriptions/{kind}/{path}/quiet-mark")
@RequiredArgsConstructor
public class QuietMarkController {

    private final QuietMarkService marks;

    @HeldResponse
    @PutMapping
    public QuietMarkView mark(
            @PathVariable UUID clusterId,
            @PathVariable String kind,
            @PathVariable String path,
            @Valid @RequestBody QuietMarkRequest request) {
        return marks.mark(clusterId, kind, path, request);
    }

    @HeldResponse
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unmark(@PathVariable UUID clusterId, @PathVariable String kind, @PathVariable String path) {
        marks.unmark(clusterId, kind, path);
    }
}
