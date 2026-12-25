package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.SeenState;
import io.github.sudoitir.rahdar.kernel.security.AdministrationAudit;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerTlsRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.TlsCertificateEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.TlsCertificateRepository;
import io.github.sudoitir.rahdar.platform.clusters.web.CertificateViews.CertificateContent;
import io.github.sudoitir.rahdar.platform.clusters.web.CertificateViews.CertificateFacts;
import io.github.sudoitir.rahdar.platform.clusters.web.CertificateViews.CertificateView;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Certificates for broker connections, uploaded instead of configured on the server (ADR-0311). A connection names one as
 * its TLS bundle, so a certificate is renewed in one place for every cluster that uses it.
 */
@Service
@RequiredArgsConstructor
public class CertificateService {

    private static final String AUDIT_TARGET = "certificate";
    private static final String MAY_WRITE =
            "@perm.can(T(io.github.sudoitir.rahdar.platform.clusters.ClusterPermissions).CLUSTER_WRITE)";

    private final TlsCertificateRepository certificates;
    private final BrokerTlsRepository connections;
    private final ClusterRepository clusters;
    private final CertificateBundles bundles;
    private final OperationGate gate;
    private final TransactionTemplate transactions;
    private final AdministrationAudit audit;
    private final ObjectProvider<CertificateUsers> others;

    /** What the gate holds of an upload. */
    record CertificateCreateParams(String name, CertificateContent content) {}

    /** What the gate holds of a renewal. */
    record CertificateReplaceParams(UUID certificateId, CertificateContent content, String seen) {}

    /** What the gate holds of a deletion. */
    record CertificateDeleteParams(UUID certificateId, String seen) {}

    /** What a renewal and a deletion act on. */
    private record State(String name, String updatedAt) {}

    @PreAuthorize(MAY_WRITE)
    @Transactional(readOnly = true)
    public List<CertificateView> list() {
        Map<String, List<String>> users = users();
        List<CertificateView> views = new ArrayList<>();
        certificates.findAllByOrderByNameAsc().forEach(c -> views.add(view(c, users)));
        for (String name : bundles.configured()) {
            if (views.stream().noneMatch(v -> v.name().equals(name))) {
                views.add(new CertificateView(
                        null, name, List.of(), null, null, null, users.getOrDefault(name, List.of())));
            }
        }
        return views;
    }

    @PreAuthorize(MAY_WRITE)
    public CertificateView create(String name, CertificateContent content) {
        requireFree(name);
        return gatedCreate(new CertificateCreateParams(name, opened(content)));
    }

    @Gated("certificate.create")
    private CertificateView gatedCreate(CertificateCreateParams p) {
        return gate.run(Operation.of(p), () -> {
            CertificateView created = transactions.execute(status -> {
                requireFree(p.name());
                return save(new TlsCertificateEntity(Ids.v7(), p.name()), p.content(), "CERTIFICATE_CREATE");
            });
            bundles.reload();
            return created;
        });
    }

    /** New content for the certificate; the clusters that use it are connected again with it. */
    @PreAuthorize(MAY_WRITE)
    public CertificateView replace(UUID id, CertificateContent content) {
        bundles.require(id);
        return gatedReplace(new CertificateReplaceParams(id, opened(content), state(id)));
    }

    /** Renews the certificate that was as it was when this was asked for. */
    @PreAuthorize(MAY_WRITE)
    public void replay(CertificateReplaceParams p) {
        gatedReplace(p);
    }

    @Gated("certificate.replace")
    private CertificateView gatedReplace(CertificateReplaceParams p) {
        return gate.run(Operation.of(p), () -> {
            CertificateView replaced = transactions.execute(status -> {
                TlsCertificateEntity certificate = seen(p.certificateId(), p.seen());
                return save(certificate, p.content(), "CERTIFICATE_REPLACE");
            });
            bundles.reload();
            return replaced;
        });
    }

    @PreAuthorize(MAY_WRITE)
    public void delete(UUID id) {
        requireUnused(bundles.require(id).getName());
        gatedDelete(new CertificateDeleteParams(id, state(id)));
    }

    /** Deletes the certificate that was as it was when this was asked for. */
    @PreAuthorize(MAY_WRITE)
    public void replay(CertificateDeleteParams p) {
        gatedDelete(p);
    }

    @Gated("certificate.delete")
    private void gatedDelete(CertificateDeleteParams p) {
        gate.run(Operation.of(p), () -> {
            transactions.executeWithoutResult(status -> {
                TlsCertificateEntity certificate = seen(p.certificateId(), p.seen());
                requireUnused(certificate.getName());
                certificates.delete(certificate);
                audit.changed("CERTIFICATE_DELETE", AUDIT_TARGET, certificate.getName(), null);
                bundles.changed();
            });
            bundles.reload();
            return null;
        });
    }

    private CertificateView save(TlsCertificateEntity certificate, CertificateContent content, String action) {
        CertificateMaterial material = read(content);
        certificate.hold(
                material.authoritiesPem(),
                material.chainPem(),
                bundles.seal(certificate.getId(), material),
                Instant.now().truncatedTo(ChronoUnit.MICROS));
        certificates.save(certificate);
        audit.changed(
                action,
                AUDIT_TARGET,
                certificate.getName(),
                Map.of(
                        "authorities",
                        String.valueOf(material.authorities().size()),
                        "client",
                        material.clientFacts()
                                .map(CertificateMaterial.Facts::fingerprint)
                                .orElse("none")));
        bundles.changed();
        return view(certificate, users());
    }

    private TlsCertificateEntity seen(UUID id, String seen) {
        certificates.lock(id);
        SeenState.requireSameKey(seen, state(id));
        return bundles.require(id);
    }

    /** What the gate compares, so that a certificate changed since is not changed again unseen. */
    String state(UUID id) {
        return SeenState.key(certificates
                .findById(id)
                .map(c -> new State(c.getName(), c.getUpdatedAt().toString()))
                .orElse(null));
    }

    String nameOf(UUID id) {
        return certificates.findById(id).map(TlsCertificateEntity::getName).orElse(id.toString());
    }

    List<String> clustersUsing(String name) {
        return users().getOrDefault(name, List.of());
    }

    /** What was given, checked and written plainly: a request that waits keeps neither a password nor stray text. */
    private static CertificateContent opened(CertificateContent given) {
        CertificateMaterial material = read(given);
        return new CertificateContent(material.authoritiesPem(), material.chainPem(), material.keyPem(), null);
    }

    static CertificateMaterial read(CertificateContent c) {
        return CertificateMaterial.read(c.authorities(), c.clientCertificate(), c.privateKey(), c.privateKeyPassword());
    }

    private void requireFree(String name) {
        if (certificates.existsByName(name) || bundles.configured().contains(name)) {
            throw new ConflictException(
                    ClustersProblems.DUPLICATE_CERTIFICATE_NAME, "There is already a certificate called " + name + ".");
        }
    }

    private void requireUnused(String name) {
        List<String> using = clustersUsing(name);
        if (!using.isEmpty()) {
            throw new ConflictException(
                    ClustersProblems.CERTIFICATE_IN_USE,
                    "The certificate is used by " + String.join(", ", using) + ". Point them at another one first.");
        }
    }

    /** The names of the clusters that use each bundle, by the bundle's name. */
    private Map<String, List<String>> users() {
        Map<UUID, String> names =
                clusters.findAll().stream().collect(Collectors.toMap(ClusterEntity::getId, ClusterEntity::getName));
        Map<String, List<String>> users = new HashMap<>();
        connections.findAll().stream()
                .filter(t -> t.getTruststoreRef() != null)
                .forEach(t -> users.computeIfAbsent(t.getTruststoreRef(), _ -> new ArrayList<>())
                        .add(names.getOrDefault(
                                t.getClusterId(), t.getClusterId().toString())));
        others.forEach(source -> source.byCertificate()
                .forEach((certificate, using) -> users.computeIfAbsent(certificate, _ -> new ArrayList<>())
                        .addAll(using)));
        users.values().forEach(Collections::sort);
        return users;
    }

    private CertificateView view(TlsCertificateEntity c, Map<String, List<String>> users) {
        CertificateMaterial shown = CertificateMaterial.certificatesOf(c.getAuthorities(), c.getClientChain());
        return new CertificateView(
                c.getId(),
                c.getName(),
                shown.authorityFacts().stream().map(CertificateService::view).toList(),
                shown.clientFacts().map(CertificateService::view).orElse(null),
                shown.expiresAt(),
                c.getUpdatedAt(),
                users.getOrDefault(c.getName(), List.of()));
    }

    private static CertificateFacts view(CertificateMaterial.Facts f) {
        return new CertificateFacts(f.subject(), f.issuer(), f.notAfter(), f.fingerprint());
    }
}
