package io.github.sudoitir.rahdar.kernel.approval.web;

import io.github.sudoitir.rahdar.kernel.approval.PolicyActivity;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicyFile;
import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicyRequest;
import io.github.sudoitir.rahdar.kernel.approval.policy.PolicyFiles;
import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyViews.ApprovalActivityView;
import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyViews.ApprovalPolicyImportRequest;
import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyViews.ApprovalPolicyImportView;
import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyViews.ApprovalPolicyUpdateRequest;
import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyViews.ApprovalPolicyView;
import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyViews.PendingPolicyChangeView;
import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyViews.PolicyTrialRequest;
import io.github.sudoitir.rahdar.kernel.approval.web.ApprovalPolicyViews.PolicyTrialsView;
import io.github.sudoitir.rahdar.kernel.core.Cursor;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import java.util.Objects;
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
 * Rahdar's own approval policies, for whoever holds {@code approval:manage}, which the service checks. Once there is a
 * policy, each change waits for a second person. What a change would do is previewed by its operation type.
 */
@RestController
@RequestMapping("/approval-policies")
@RequiredArgsConstructor
public class ApprovalPolicyController {

    private final ApprovalPolicies policies;
    private final PolicyFiles files;
    private final PolicyActivity activity;

    /** The policies in force, by name. With none, nothing is held unless a plugin decides. */
    @GetMapping
    public CursorPage<ApprovalPolicyView> list(
            @RequestParam(required = false) UUID cursor, @RequestParam(required = false) Integer size) {
        return policies.list(cursor, CursorPage.size(size)).map(ApprovalPolicyView::of);
    }

    /** The changes of policies that wait for a second person, newest first. */
    @GetMapping("/pending")
    public PagedView<PendingPolicyChangeView> pending() {
        return PagedView.whole(policies.pending()).map(PendingPolicyChangeView::of);
    }

    /**
     * What approvals did in the last 30 days, what waits now and who can approve. It counts every change, also on clusters
     * the caller may not see.
     */
    @GetMapping("/activity")
    public ApprovalActivityView activity() {
        return ApprovalActivityView.of(activity.activity());
    }

    /**
     * What policies would have held of the changes of the last 30 days, each on its own. It stores nothing, and a policy
     * need not be complete: only what it covers counts, not its name or how it is approved.
     */
    @PostMapping("/trial")
    public PolicyTrialsView trial(@RequestBody PolicyTrialRequest request) {
        if (request.policies() == null || request.policies().stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("A trial needs policies.");
        }
        return PolicyTrialsView.of(activity.tried(
                request.policies().stream().map(ApprovalPolicyRequest::toDraft).toList()));
    }

    /** Every version of every policy, the deleted ones included, as a file that {@code /import} reads. */
    @GetMapping("/export")
    public ApprovalPolicyFile export() {
        return files.export();
    }

    /**
     * Takes policies from a file, with their ids, versions, authors and times. While a plugin decides they are stored and
     * wait until it is disabled; without one they are a change that a second person approves. Sending the same file again
     * changes nothing. {@code dryRun=true} says what would happen to each policy.
     */
    @HeldResponse
    @PostMapping("/import")
    public ApprovalPolicyImportView importPolicies(
            @RequestBody ApprovalPolicyImportRequest request, @RequestParam(defaultValue = "false") boolean dryRun) {
        if (request.file() == null) {
            throw new IllegalArgumentException("An import needs a file.");
        }
        return ApprovalPolicyImportView.of(files.importPolicies(
                request.file(),
                request.operationTypes(),
                request.managePermission(),
                Boolean.TRUE.equals(request.leaveOutInvalid()),
                dryRun));
    }

    /** Forgets the policies that wait to take over from the plugin that decides now, and takes back what roles got for them. */
    @DeleteMapping("/hand-over")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void withdraw() {
        files.withdraw();
    }

    @GetMapping("/{policyId}")
    public ApprovalPolicyView get(@PathVariable UUID policyId) {
        return ApprovalPolicyView.of(policies.get(policyId));
    }

    /** Every version of a policy, newest first, also of one that was deleted. */
    @GetMapping("/{policyId}/versions")
    public CursorPage<ApprovalPolicyView> versions(
            @PathVariable UUID policyId,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer size) {
        return policies.versions(policyId, Cursor.decode(cursor), CursorPage.size(size))
                .map(ApprovalPolicyView::of);
    }

    @HeldResponse
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApprovalPolicyView create(@RequestBody ApprovalPolicyRequest policy) {
        return ApprovalPolicyView.of(policies.create(policy.toDraft()));
    }

    @HeldResponse
    @PutMapping("/{policyId}")
    public ApprovalPolicyView update(@PathVariable UUID policyId, @RequestBody ApprovalPolicyUpdateRequest request) {
        if (request.baseVersion() == null || request.policy() == null) {
            throw new IllegalArgumentException("A change needs baseVersion and policy.");
        }
        return ApprovalPolicyView.of(policies.update(
                policyId, request.baseVersion(), request.policy().toDraft()));
    }

    @HeldResponse
    @DeleteMapping("/{policyId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID policyId, @RequestParam int baseVersion) {
        policies.delete(policyId, baseVersion);
    }
}
