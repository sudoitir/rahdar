package io.github.sudoitir.rahdar.feature.auditexport.web;

import io.github.sudoitir.rahdar.feature.auditexport.AuditChain;
import io.github.sudoitir.rahdar.feature.auditexport.AuditChainVerifications;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditChainViews.AuditChainEntryView;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditChainViews.AuditChainVerificationRequest;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditChainViews.AuditChainVerificationView;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditChainViews.AuditChainView;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The hash chain over the audit trail and its verification, for whoever holds {@code audit:chain}, which the services
 * check. No answer has the content of an audit record.
 */
@RestController
@RequestMapping("/audit-chain")
@RequiredArgsConstructor
public class AuditChainController {

    private final AuditChain chain;
    private final AuditChainVerifications verifications;

    @GetMapping
    public AuditChainView get() {
        return AuditChainView.of(chain.overview());
    }

    /** Adds all audit records there are, the oldest first, and then each new one. */
    @PostMapping("/start")
    public AuditChainView start() {
        return AuditChainView.of(chain.start());
    }

    /** Keeps the entries. When it is turned on again it goes on after the newest one. */
    @HeldResponse
    @PostMapping("/stop")
    public AuditChainView stop() {
        return AuditChainView.of(chain.stop());
    }

    /** Newest first, without the content of the records. */
    @GetMapping("/entries")
    public CursorPage<AuditChainEntryView> entries(
            @RequestParam(required = false) Long cursor, @RequestParam(required = false) Integer size) {
        return chain.entries(cursor, CursorPage.size(size)).map(AuditChainEntryView::of);
    }

    /** Newest first; the last 100 are kept. */
    @GetMapping("/verifications")
    public CursorPage<AuditChainVerificationView> verifications(
            @RequestParam(required = false) UUID cursor, @RequestParam(required = false) Integer size) {
        return verifications.list(cursor, CursorPage.size(size)).map(AuditChainVerificationView::of);
    }

    @GetMapping("/verifications/{id}")
    public AuditChainVerificationView verification(@PathVariable UUID id) {
        return AuditChainVerificationView.of(verifications.get(id));
    }

    /** Starts one in the background. Read it by its id to see how far it is. */
    @PostMapping("/verifications")
    @ResponseStatus(HttpStatus.CREATED)
    public AuditChainVerificationView verify(@RequestBody(required = false) AuditChainVerificationRequest request) {
        return AuditChainVerificationView.of(
                verifications.request(request == null ? List.of() : request.toHeads()));
    }

    @PostMapping("/verifications/{id}/cancel")
    public AuditChainVerificationView cancel(@PathVariable UUID id) {
        return AuditChainVerificationView.of(verifications.cancel(id));
    }
}
