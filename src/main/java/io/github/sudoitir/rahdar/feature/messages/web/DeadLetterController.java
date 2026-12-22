package io.github.sudoitir.rahdar.feature.messages.web;

import io.github.sudoitir.rahdar.feature.messages.DeadLetterConventions;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterExclusions;
import io.github.sudoitir.rahdar.feature.messages.DeadLetterMappings;
import io.github.sudoitir.rahdar.feature.messages.DlqService;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterExclusion;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterExclusionRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMapping;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterMappingRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterRule;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterRulePreview;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterRuleRequest;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterRuleSwitch;
import io.github.sudoitir.rahdar.feature.messages.web.MessageViews.DeadLetterView;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dead-letter / expiry management (ADR-0021, D8). The addresses come from the broker's own address settings, and on
 * a log system also from naming rules and the operator's mappings (ADR-0273); when the settings were never read the
 * response says so ({@code settingsAvailable = false}) rather than guessing.
 */
@RestController
@RequestMapping("/clusters/{clusterId}/dead-letters")
@RequiredArgsConstructor
public class DeadLetterController {

    private final DlqService dlq;
    private final DeadLetterMappings mappings;
    private final DeadLetterConventions conventions;
    private final DeadLetterExclusions exclusions;

    @GetMapping
    public DeadLetterView view(@PathVariable UUID clusterId) {
        return dlq.view(clusterId);
    }

    @GetMapping("/mappings")
    public PagedView<DeadLetterMapping> mappings(
            @PathVariable UUID clusterId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(mappings.list(clusterId), null);
    }

    @HeldResponse
    @PutMapping("/mappings")
    public DeadLetterMapping map(@PathVariable UUID clusterId, @Valid @RequestBody DeadLetterMappingRequest request) {
        return mappings.put(clusterId, request);
    }

    @HeldResponse
    @DeleteMapping("/mappings/{mappingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unmap(@PathVariable UUID clusterId, @PathVariable UUID mappingId) {
        mappings.delete(clusterId, mappingId);
    }

    @GetMapping("/rules")
    public PagedView<DeadLetterRule> rules(
            @PathVariable UUID clusterId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(conventions.list(clusterId), null);
    }

    @HeldResponse
    @PostMapping("/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public DeadLetterRule addRule(@PathVariable UUID clusterId, @Valid @RequestBody DeadLetterRuleRequest request) {
        return conventions.add(clusterId, request.pattern());
    }

    @HeldResponse
    @PutMapping("/rules/{ruleId}")
    public DeadLetterRule switchRule(
            @PathVariable UUID clusterId, @PathVariable String ruleId, @Valid @RequestBody DeadLetterRuleSwitch body) {
        return conventions.switchRule(clusterId, ruleId, body.enabled());
    }

    @HeldResponse
    @DeleteMapping("/rules/{ruleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeRule(@PathVariable UUID clusterId, @PathVariable String ruleId) {
        conventions.remove(clusterId, ruleId);
    }

    @GetMapping("/rules/preview")
    public DeadLetterRulePreview preview(@PathVariable UUID clusterId, @RequestParam(required = false) String pattern) {
        return conventions.preview(clusterId, pattern);
    }

    @GetMapping("/exclusions")
    public PagedView<DeadLetterExclusion> exclusions(
            @PathVariable UUID clusterId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(exclusions.list(clusterId), null);
    }

    @HeldResponse
    @PutMapping("/exclusions")
    public DeadLetterExclusion exclude(
            @PathVariable UUID clusterId, @Valid @RequestBody DeadLetterExclusionRequest request) {
        return exclusions.exclude(clusterId, request);
    }

    @HeldResponse
    @DeleteMapping("/exclusions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void include(@PathVariable UUID clusterId, @RequestParam String topic) {
        exclusions.include(clusterId, topic);
    }
}
