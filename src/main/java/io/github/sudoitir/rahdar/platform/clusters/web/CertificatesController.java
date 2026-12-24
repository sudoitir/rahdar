package io.github.sudoitir.rahdar.platform.clusters.web;

import io.github.sudoitir.rahdar.kernel.core.PagedView;
import io.github.sudoitir.rahdar.kernel.core.ResourceQuery;
import io.github.sudoitir.rahdar.kernel.gate.HeldResponse;
import io.github.sudoitir.rahdar.platform.clusters.CertificateService;
import io.github.sudoitir.rahdar.platform.clusters.web.CertificateViews.CertificateContent;
import io.github.sudoitir.rahdar.platform.clusters.web.CertificateViews.CertificateView;
import io.github.sudoitir.rahdar.platform.clusters.web.CertificateViews.CreateCertificateRequest;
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

/** Certificates for broker connections. */
@RestController
@RequestMapping("/certificates")
@RequiredArgsConstructor
public class CertificatesController {

    private final CertificateService certificates;

    @GetMapping
    public PagedView<CertificateView> list(
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return ResourceQuery.ofPage(page, size).paginate(certificates.list(), null);
    }

    @HeldResponse
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public CertificateView create(@Valid @RequestBody CreateCertificateRequest request) {
        return certificates.create(request.name(), request.content());
    }

    @HeldResponse
    @PutMapping("/{certificateId}")
    public CertificateView replace(@PathVariable UUID certificateId, @Valid @RequestBody CertificateContent content) {
        return certificates.replace(certificateId, content);
    }

    @HeldResponse
    @DeleteMapping("/{certificateId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID certificateId) {
        certificates.delete(certificateId);
    }
}
