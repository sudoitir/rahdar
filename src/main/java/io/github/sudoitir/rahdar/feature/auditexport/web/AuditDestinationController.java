package io.github.sudoitir.rahdar.feature.auditexport.web;

import io.github.sudoitir.rahdar.feature.auditexport.AuditDestinations;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditDestinationViews.AuditDestinationRequest;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditDestinationViews.AuditDestinationResendRequest;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditDestinationViews.AuditDestinationResendView;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditDestinationViews.AuditDestinationSkipRequest;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditDestinationViews.AuditDestinationTestView;
import io.github.sudoitir.rahdar.feature.auditexport.web.AuditDestinationViews.AuditDestinationView;
import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import jakarta.validation.Valid;
import java.time.Instant;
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
 * The security tools that receive the audit trail, for whoever holds {@code audit:forward}, which the service checks. No
 * answer has a secret or an audit record in it.
 */
@RestController
@RequestMapping("/audit-destinations")
@RequiredArgsConstructor
public class AuditDestinationController {

    private final AuditDestinations destinations;

    @GetMapping
    public PagedView<AuditDestinationView> list(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size)
                .paginate(
                        destinations.list().stream()
                                .map(AuditDestinationView::of)
                                .toList(),
                        null);
    }

    @GetMapping("/{id}")
    public AuditDestinationView get(@PathVariable UUID id) {
        return AuditDestinationView.of(destinations.get(id));
    }

    /** It gets what is recorded from now on. The audit chain is turned on when it is off. Refused while an older release runs. */
    @HeldResponse
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AuditDestinationView create(@Valid @RequestBody AuditDestinationRequest request) {
        return AuditDestinationView.of(destinations.create(request.toRequest()));
    }

    /** Replaces the name, the settings and the switch. It goes on where it was. */
    @HeldResponse
    @PutMapping("/{id}")
    public AuditDestinationView update(@PathVariable UUID id, @Valid @RequestBody AuditDestinationRequest request) {
        return AuditDestinationView.of(destinations.update(id, request.toRequest()));
    }

    @HeldResponse
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id) {
        destinations.delete(id);
    }

    /** Sends one test message, which is not on the chain. */
    @PostMapping("/{id}/test")
    public AuditDestinationTestView test(@PathVariable UUID id) {
        return AuditDestinationTestView.of(destinations.test(id));
    }

    /** Leaves out the entry the destination refuses now. It gets a GAP message in its place. */
    @HeldResponse
    @PostMapping("/{id}/skip")
    public AuditDestinationView skip(@PathVariable UUID id, @Valid @RequestBody AuditDestinationSkipRequest request) {
        return AuditDestinationView.of(destinations.skip(id, request.entry()));
    }

    /** What sending again from a time on would send. It changes nothing. */
    @GetMapping("/{id}/resend")
    public AuditDestinationResendView previewResend(@PathVariable UUID id, @RequestParam Instant from) {
        return AuditDestinationResendView.of(destinations.previewResend(id, from));
    }

    /**
     * Sends again what was written at that time or later, as far back as the chain goes. New audit records wait until it has
     * arrived. For what a receiver lost on its own side.
     */
    @HeldResponse
    @PostMapping("/{id}/resend")
    public AuditDestinationView resend(
            @PathVariable UUID id, @Valid @RequestBody AuditDestinationResendRequest request) {
        return AuditDestinationView.of(destinations.resend(id, request.from()));
    }
}
