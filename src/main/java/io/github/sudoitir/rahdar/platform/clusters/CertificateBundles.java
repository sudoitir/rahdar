package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.replica.BusResumed;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.BrokerNotifications;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerTlsEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.BrokerTlsRepository;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.TlsCertificateEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.TlsCertificateRepository;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.net.ssl.X509TrustManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundleRegistry;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.ssl.SslManagerBundle;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Offers the uploaded certificates to connections as SSL bundles, beside the configured ones, on every replica. A bundle
 * that changes is replaced in the registry, and the clusters that use it are connected again; a receiver that is open, of
 * a capture or a transfer, keeps what it has until its link drops, so that no work in progress is cut. A configured
 * bundle keeps its name: an uploaded one of the same name is left out and logged.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CertificateBundles implements SmartInitializingSingleton {

    /** Additional authenticated data kind of the sealed key. */
    private static final String AAD_KIND = "tls.private-key";

    private static final String SIGNAL = "tls-certificates";

    /** How long a change that was not heard, as while this replica started, can go unnoticed. */
    static final Duration REFRESH_INTERVAL = Duration.ofSeconds(30);

    private final TlsCertificateRepository certificates;
    private final SslBundleRegistry registry;
    private final SslBundles bundles;
    private final SecretVault vault;
    private final RahdarBus bus;
    private final BrokerTlsRepository connections;
    private final BrokerGateway gateway;
    private final BrokerNotifications notifications;

    /** The uploaded bundles this replica has registered, by name, with the change each is from; {@code null} once removed. */
    private final Map<String, Instant> registered = new HashMap<>();

    /** Before anything connects to a broker. */
    @Override
    public void afterSingletonsInstantiated() {
        reload();
    }

    /** Reads them again here at once, and on every replica when the writing transaction commits. */
    void changed() {
        bus.publish(new ReplicaSignal(SIGNAL, ""));
    }

    @EventListener(condition = "#signal.kind() == '" + SIGNAL + "'")
    void onSignal(ReplicaSignal signal) {
        reload();
    }

    /** The bus was down: a certificate may have changed in the gap. */
    @EventListener
    void onBusResumed(BusResumed resumed) {
        reload();
    }

    synchronized void reload() {
        List<TlsCertificateEntity> stored = certificates.findAllByOrderByNameAsc();
        Set<String> present = new HashSet<>();
        for (TlsCertificateEntity certificate : stored) {
            present.add(certificate.getName());
            if (certificate.getUpdatedAt().equals(registered.get(certificate.getName()))) {
                continue;
            }
            try {
                offer(certificate.getName(), open(certificate).bundle(), certificate.getUpdatedAt());
            } catch (RuntimeException e) {
                log.warn(
                        "The uploaded certificate '{}' cannot be used: {}. Upload it again.",
                        certificate.getName(),
                        e.toString());
            }
        }
        for (Map.Entry<String, Instant> entry : registered.entrySet()) {
            if (entry.getValue() != null && !present.contains(entry.getKey())) {
                registry.updateBundle(entry.getKey(), removed(entry.getKey()));
                entry.setValue(null);
            }
        }
    }

    private void offer(String name, SslBundle bundle, Instant at) {
        if (registered.containsKey(name)) {
            registry.updateBundle(name, bundle);
            Thread.startVirtualThread(() -> connectAgain(name));
        } else if (bundles.getBundleNames().contains(name)) {
            log.warn("The uploaded certificate '{}' is not used: the configuration has a bundle of that name.", name);
            return;
        } else {
            registry.registerBundle(name, bundle);
        }
        registered.put(name, at);
    }

    /** Off the bus thread: closing what is open waits for the brokers. */
    private void connectAgain(String name) {
        for (BrokerTlsEntity connection : connections.findAll()) {
            if (!name.equals(connection.getTruststoreRef())) {
                continue;
            }
            try {
                // The next pass over the cluster subscribes to its notifications again, over a new link.
                notifications.forget(connection.getClusterId());
                gateway.rereadBrokers(connection.getClusterId());
            } catch (RuntimeException e) {
                log.warn(
                        "Cluster {} could not be connected again with the new certificate '{}': {}",
                        connection.getClusterId(),
                        name,
                        e.toString());
            }
        }
    }

    /** The registry has no removal, so what is left in a removed bundle's place refuses to connect. */
    private static SslBundle removed(String name) {
        return SslBundle.of(null, null, null, null, SslManagerBundle.from(new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw new CertificateException("The certificate '" + name + "' was deleted");
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                checkClientTrusted(chain, authType);
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        }));
    }

    /** The configured bundles, which only the configuration changes. */
    synchronized List<String> configured() {
        return bundles.getBundleNames().stream()
                .filter(name -> !registered.containsKey(name))
                .sorted()
                .toList();
    }

    byte[] seal(UUID id, CertificateMaterial material) {
        return material.keyPem() == null ? null : vault.seal(SecretVault.aad(id, AAD_KIND), material.keyPem());
    }

    CertificateMaterial open(TlsCertificateEntity certificate) {
        String key = certificate.getSealed() == null
                ? null
                : vault.open(SecretVault.aad(certificate.getId(), AAD_KIND), certificate.getSealed());
        return CertificateMaterial.read(certificate.getAuthorities(), certificate.getClientChain(), key, null);
    }

    TlsCertificateEntity require(UUID id) {
        return certificates.findById(id).orElseThrow(() -> new NotFoundException("certificate", id));
    }
}
