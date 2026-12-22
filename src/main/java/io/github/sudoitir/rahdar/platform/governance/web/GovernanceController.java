package io.github.sudoitir.rahdar.platform.governance.web;

import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.platform.governance.FindingsService;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRemasking;
import io.github.sudoitir.rahdar.platform.governance.GovernanceRuleService;
import io.github.sudoitir.rahdar.platform.governance.web.GovernanceRuleViews.RuleRequest;
import io.github.sudoitir.rahdar.platform.governance.web.GovernanceRuleViews.RuleView;
import jakarta.validation.Valid;
import java.util.Locale;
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

/** The content policy's administration surface (data-governance spec). Permissions are checked in the services. */
@RestController
@RequestMapping("/governance")
@RequiredArgsConstructor
public class GovernanceController {

    private final GovernanceRuleService rules;
    private final GovernanceRemasking remasking;
    private final FindingsService findings;

    /** The classification inbox. {@code status} is OPEN by default; ALL lists every finding. */
    @GetMapping("/findings")
    public PagedView<FindingViews.FindingView> findings(
            @RequestParam(defaultValue = "OPEN") String status,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size)
                .paginate(findings.list("ALL".equalsIgnoreCase(status) ? null : status.toUpperCase(Locale.ROOT)), null);
    }

    @HeldResponse
    @PostMapping("/findings/{findingId}/confirm")
    public FindingViews.FindingView confirm(@PathVariable UUID findingId) {
        return findings.confirm(findingId);
    }

    @HeldResponse
    @PostMapping("/findings/{findingId}/dismiss")
    public FindingViews.FindingView dismiss(@PathVariable UUID findingId) {
        return findings.dismiss(findingId);
    }

    /** How many stored rows are still masked under an earlier policy version. */
    @GetMapping("/remask")
    public GovernanceRuleViews.PolicyView remask() {
        return remasking.progress();
    }

    @GetMapping("/rules")
    public PagedView<RuleView> rules(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(rules.list(), null);
    }

    @HeldResponse
    @PostMapping("/rules")
    @ResponseStatus(HttpStatus.CREATED)
    public RuleView create(@Valid @RequestBody RuleRequest request) {
        return rules.create(request);
    }

    @HeldResponse
    @PutMapping("/rules/{ruleId}")
    public RuleView update(@PathVariable UUID ruleId, @Valid @RequestBody RuleRequest request) {
        return rules.update(ruleId, request);
    }

    @HeldResponse
    @DeleteMapping("/rules/{ruleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID ruleId) {
        rules.delete(ruleId);
    }
}
