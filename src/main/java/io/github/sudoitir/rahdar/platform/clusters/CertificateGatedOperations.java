package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.gate.DeclaredOperation;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.platform.clusters.CertificateService.CertificateCreateParams;
import io.github.sudoitir.rahdar.platform.clusters.CertificateService.CertificateDeleteParams;
import io.github.sudoitir.rahdar.platform.clusters.CertificateService.CertificateReplaceParams;
import io.github.sudoitir.rahdar.platform.clusters.web.CertificateViews.CertificateContent;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The gated certificate operations: each decides which brokers are trusted, or who Rahdar is to them. */
@Configuration(proxyBeanMethods = false)
class CertificateGatedOperations {

    private static final String LABEL = "Certificate";
    private static final String UNIT = "clusters";
    private static final Set<String> SECRETS = Set.of("/content/privateKey", "/content/privateKeyPassword");

    @Bean
    GatedOperation<CertificateCreateParams> certificateCreateOperation(CertificateService certificates) {
        return new DeclaredOperation<>(
                "certificate.create", CertificateCreateParams.class, Set.of(Trait.ACCESS_CONTROL)) {
            @Override
            public OperationScope scope(CertificateCreateParams p) {
                return OperationScope.GLOBAL;
            }

            @Override
            public String summary(CertificateCreateParams p) {
                return "Add certificate " + p.name();
            }

            @Override
            public List<DisplayRow> display(CertificateCreateParams p) {
                return rows(p.name(), p.content());
            }

            @Override
            public Set<String> redactedPaths() {
                return SECRETS;
            }

            @Override
            public Effect estimate(CertificateCreateParams p) {
                return new Effect(0, UNIT, "name:" + p.name(), null);
            }

            @Override
            public void replay(CertificateCreateParams p) {
                certificates.create(p.name(), p.content());
            }
        };
    }

    @Bean
    GatedOperation<CertificateReplaceParams> certificateReplaceOperation(CertificateService certificates) {
        return new DeclaredOperation<>(
                "certificate.replace", CertificateReplaceParams.class, Set.of(Trait.ACCESS_CONTROL)) {
            @Override
            public OperationScope scope(CertificateReplaceParams p) {
                return OperationScope.GLOBAL;
            }

            @Override
            public String summary(CertificateReplaceParams p) {
                return "Replace certificate " + certificates.nameOf(p.certificateId());
            }

            @Override
            public List<DisplayRow> display(CertificateReplaceParams p) {
                String name = certificates.nameOf(p.certificateId());
                List<DisplayRow> rows = rows(name, p.content());
                rows.add(DisplayRow.of("Used by", using(certificates, name)));
                return rows;
            }

            @Override
            public Set<String> redactedPaths() {
                return SECRETS;
            }

            @Override
            public Effect estimate(CertificateReplaceParams p) {
                return new Effect(
                        certificates
                                .clustersUsing(certificates.nameOf(p.certificateId()))
                                .size(),
                        UNIT,
                        certificates.state(p.certificateId()),
                        "They are connected again with it.");
            }

            @Override
            public void replay(CertificateReplaceParams p) {
                certificates.replay(p);
            }
        };
    }

    @Bean
    GatedOperation<CertificateDeleteParams> certificateDeleteOperation(CertificateService certificates) {
        return new DeclaredOperation<>(
                "certificate.delete", CertificateDeleteParams.class, Set.of(Trait.ACCESS_CONTROL, Trait.DESTRUCTIVE)) {
            @Override
            public OperationScope scope(CertificateDeleteParams p) {
                return OperationScope.GLOBAL;
            }

            @Override
            public String summary(CertificateDeleteParams p) {
                return "Delete certificate " + certificates.nameOf(p.certificateId());
            }

            @Override
            public List<DisplayRow> display(CertificateDeleteParams p) {
                return List.of(new DisplayRow(LABEL, certificates.nameOf(p.certificateId()), null));
            }

            @Override
            public Effect estimate(CertificateDeleteParams p) {
                return new Effect(1, "certificates", certificates.state(p.certificateId()), null);
            }

            @Override
            public void replay(CertificateDeleteParams p) {
                certificates.replay(p);
            }
        };
    }

    /** What a reader needs to decide: whom it trusts and who it is, by the certificates' own words. */
    private static List<DisplayRow> rows(String name, CertificateContent content) {
        CertificateMaterial material =
                CertificateMaterial.certificatesOf(content.authorities(), content.clientCertificate());
        List<DisplayRow> rows = new ArrayList<>();
        rows.add(DisplayRow.of(LABEL, name));
        material.authorityFacts().forEach(f -> rows.add(DisplayRow.of("Trusts", text(f))));
        material.clientFacts().ifPresent(f -> rows.add(DisplayRow.of("Client certificate", text(f))));
        return rows;
    }

    private static String text(CertificateMaterial.Facts f) {
        return f.subject() + ", until " + f.notAfter() + ", SHA-256 " + f.fingerprint();
    }

    private static String using(CertificateService certificates, String name) {
        List<String> using = certificates.clustersUsing(name);
        return using.isEmpty() ? "no cluster" : String.join(", ", using);
    }
}
