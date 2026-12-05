package io.github.sudoitir.rahdar.feature.messages.web;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings;
import io.github.sudoitir.rahdar.feature.messages.DlqService;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMapping;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMappingRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterSuggestion;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dead-letter / expiry management (ADR-0021, D8). The addresses come from the
 * broker's own address settings — when that read fails the response says so
 * ({@code settingsAvailable = false}) rather than guessing from names.
 */
@RestController
@RequestMapping("/clusters/{clusterId}/dead-letters")
@RequiredArgsConstructor
public class DeadLetterController {

    private final DlqService dlq;
    private final DeadLetterMappings mappings;

    @GetMapping
    public DeadLetterView view(@PathVariable UUID clusterId) {
        return dlq.view(clusterId);
    }

    @GetMapping("/mappings")
    public PagedView<DeadLetterMapping> mappings(@PathVariable UUID clusterId) {
        return ResourceQuery.ofPage(null, null).paginate(mappings.list(clusterId), null);
    }

    @GetMapping("/mappings/suggestions")
    public PagedView<DeadLetterSuggestion> suggestions(@PathVariable UUID clusterId) {
        return ResourceQuery.ofPage(null, null).paginate(mappings.suggestions(clusterId), null);
    }

    @PutMapping("/mappings")
    public DeadLetterMapping map(@PathVariable UUID clusterId, @Valid @RequestBody DeadLetterMappingRequest request) {
        return mappings.put(clusterId, request);
    }

    @DeleteMapping("/mappings/{mappingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unmap(@PathVariable UUID clusterId, @PathVariable UUID mappingId) {
        mappings.delete(clusterId, mappingId);
    }
}
