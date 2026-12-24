package io.github.sudoitir.rahdar.feature.auditexport.wire;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;
import org.springframework.boot.ssl.pem.PemContent;

/**
 * Whom a destination's connection trusts: Java's own certificate authorities, and those of the destination besides them.
 * There is no way to turn the check off.
 */
public final class TlsTrust {

    private TlsTrust() {}

    /**
     * @param caPem more certificate authorities as PEM; null or blank for Java's own alone
     * @throws IllegalArgumentException when it is not that
     */
    public static SSLContext context(String caPem) {
        List<X509Certificate> added = certificates(caPem);
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, managers(added.isEmpty() ? null : storeWith(added)), null);
            return context;
        } catch (GeneralSecurityException | IOException e) {
            throw new IllegalStateException("TLS cannot be set up in this JVM", e);
        }
    }

    /** SHA-256 fingerprints of the certificates that are added, which two people can compare. */
    public static List<String> fingerprints(String caPem) {
        List<String> prints = new ArrayList<>();
        try {
            for (X509Certificate certificate : certificates(caPem)) {
                prints.add(HexFormat.ofDelimiter(":")
                        .withUpperCase()
                        .formatHex(MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded())));
            }
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("A certificate cannot be fingerprinted in this JVM", e);
        }
        return prints;
    }

    /**
     * The certificates of this text and nothing else that is in it; null when there is no text.
     *
     * @throws IllegalArgumentException when it holds none, or a private key, which nobody here needs
     */
    public static String certificatesOnly(String pem) {
        if (pem == null || pem.isBlank()) {
            return null;
        }
        if (pem.contains("PRIVATE KEY")) {
            throw new IllegalArgumentException(
                    "settings.caPem: it holds a private key. Give the certificate alone, and replace the key if others"
                            + " can have seen it");
        }
        Base64.Encoder base64 = Base64.getMimeEncoder(64, new byte[] {'\n'});
        StringBuilder only = new StringBuilder();
        try {
            for (X509Certificate certificate : certificates(pem)) {
                only.append("-----BEGIN CERTIFICATE-----\n")
                        .append(base64.encodeToString(certificate.getEncoded()))
                        .append("\n-----END CERTIFICATE-----\n");
            }
        } catch (CertificateEncodingException e) {
            throw new IllegalStateException("A certificate cannot be encoded in this JVM", e);
        }
        return only.toString().strip();
    }

    private static List<X509Certificate> certificates(String pem) {
        if (pem == null || pem.isBlank()) {
            return List.of();
        }
        List<X509Certificate> certificates;
        try {
            PemContent content = PemContent.of(pem);
            certificates = content == null ? List.of() : content.getCertificates();
        } catch (RuntimeException _) {
            certificates = List.of();
        }
        if (certificates.isEmpty()) {
            throw new IllegalArgumentException("settings.caPem: it holds no certificate in PEM format");
        }
        return certificates;
    }

    private static TrustManager[] managers(KeyStore store) throws GeneralSecurityException {
        TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(store);
        return factory.getTrustManagers();
    }

    private static KeyStore storeWith(List<X509Certificate> added) throws GeneralSecurityException, IOException {
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        int n = 0;
        for (TrustManager manager : managers(null)) {
            if (manager instanceof X509TrustManager java) {
                for (X509Certificate certificate : java.getAcceptedIssuers()) {
                    store.setCertificateEntry("java-" + n++, certificate);
                }
            }
        }
        for (X509Certificate certificate : added) {
            store.setCertificateEntry("destination-" + n++, certificate);
        }
        return store;
    }
}
