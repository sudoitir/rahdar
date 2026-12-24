package io.github.sudoitir.rahdar.kernel.auditfeed.web;

import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHold;
import io.github.sudoitir.rahdar.kernel.auditfeed.LegalHolds;
import io.github.sudoitir.rahdar.kernel.auditfeed.web.LegalHoldViews.LegalHoldPage;
import io.github.sudoitir.rahdar.kernel.auditfeed.web.LegalHoldViews.LegalHoldPreviewView;
import io.github.sudoitir.rahdar.kernel.auditfeed.web.LegalHoldViews.LegalHoldRecords;
import io.github.sudoitir.rahdar.kernel.auditfeed.web.LegalHoldViews.LegalHoldReleaseRequest;
import io.github.sudoitir.rahdar.kernel.auditfeed.web.LegalHoldViews.LegalHoldRequest;
import io.github.sudoitir.rahdar.kernel.auditfeed.web.LegalHoldViews.LegalHoldView;
import io.github.sudoitir.rahdar.kernel.auditfeed.web.LegalHoldViews.PendingReleaseView;
import io.github.sudoitir.rahdar.kernel.auditfeed.web.LegalHoldViews.PlacedLegalHoldView;
import io.github.sudoitir.rahdar.kernel.core.CursorPage;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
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
 * Legal holds on the audit trail, for whoever holds {@code audit:hold}, which the service checks. A hold is placed at
 * once; its release can wait for a second person. There is no deleting: a released hold stays in the list.
 */
@RestController
@RequestMapping("/legal-holds")
@RequiredArgsConstructor
public class LegalHoldController {

    private final LegalHolds holds;

    /** Newest first. {@code active=true} lists only the active holds and {@code active=false} only the released ones. */
    @GetMapping
    public LegalHoldPage list(
            @RequestParam(required = false) Boolean active,
            @RequestParam(required = false) UUID cursor,
            @RequestParam(required = false) Integer size) {
        return LegalHoldPage.of(holds.list(active, cursor, CursorPage.size(size)), holds.standing());
    }

    @GetMapping("/{id}")
    public LegalHoldView get(@PathVariable UUID id) {
        return LegalHoldView.of(holds.get(id));
    }

    /** How many records a hold would cover now, and of which months. It stops counting after a few seconds and says so. */
    @PostMapping("/preview")
    public LegalHoldPreviewView preview(@RequestBody LegalHoldRecords records) {
        return LegalHoldPreviewView.of(holds.preview(records.toHold()));
    }

    /** The releases that wait for a second person, newest first. */
    @GetMapping("/pending")
    public PagedView<PendingReleaseView> pending() {
        return PagedView.whole(holds.pendingReleases()).map(PendingReleaseView::of);
    }

    /** Says how many records it covers, so that a name nobody has is noticed. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PlacedLegalHoldView place(@RequestBody LegalHoldRequest request) {
        if (request.records() == null) {
            throw new IllegalArgumentException("A legal hold needs records.");
        }
        LegalHold hold = holds.place(request.reason(), request.records().toHold());
        return PlacedLegalHoldView.of(hold, holds.covered(hold));
    }

    @HeldResponse
    @PostMapping("/{id}/release")
    public LegalHoldView release(@PathVariable UUID id, @RequestBody LegalHoldReleaseRequest request) {
        return LegalHoldView.of(holds.release(id, request.reason()));
    }
}
