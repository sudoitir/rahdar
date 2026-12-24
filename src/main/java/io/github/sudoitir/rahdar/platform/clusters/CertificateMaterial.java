package io.github.sudoitir.rahdar.platform.clusters;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.pem.PemContent;
import org.springframework.boot.ssl.pem.PemSslStore;
import org.springframework.boot.ssl.pem.PemSslStoreBundle;

/**
 * Uploaded TLS material, read and checked: the authorities the brokers are checked against, and the certificate shown to
 * them with its private key. Either may be absent, not both. Its text never shows the key.
 */
record CertificateMaterial(List<X509Certificate> authorities, List<X509Certificate> chain, PrivateKey key) {

    private static final int MAX_CERTIFICATES = 500;
    private static final String KEY_MARK = "PRIVATE KEY-----";
    private static final Pattern KEY_BLOCK =
            Pattern.compile("-----BEGIN [A-Z ]*PRIVATE KEY-----.*?-----END [A-Z ]*PRIVATE KEY-----", Pattern.DOTALL);
    private static final byte[] PROOF = "certificate and key belong together".getBytes(StandardCharsets.UTF_8);

    /** What a certificate says of itself. */
    record Facts(String subject, String issuer, Instant notAfter, String fingerprint) {}

    /**
     * Reads PEM text.
     *
     * @param keyPassword opens an encrypted key; the key is kept without it, under Rahdar's own encryption
     * @throws IllegalArgumentException naming what is wrong, never quoting the text
     */
    static CertificateMaterial read(String authorities, String chain, String key, String keyPassword) {
        if (blank(authorities) && blank(chain)) {
            throw new IllegalArgumentException("Give the authorities' certificates, a client certificate, or both.");
        }
        if (blank(key) && !blank(chain) && chain.contains(KEY_MARK)) {
            // One file with both, as openssl pkcs12 writes it.
            return read(authorities, withoutKeys(chain), chain, keyPassword);
        }
        if (blank(chain) != blank(key)) {
            throw new IllegalArgumentException("A client certificate and its private key go together: give both.");
        }
        List<X509Certificate> trusted =
                blank(authorities) ? List.of() : certificates("authorities' certificates", authorities);
        if (blank(chain)) {
            return new CertificateMaterial(trusted, List.of(), null);
        }
        List<X509Certificate> shown = certificates("client certificate", chain);
        PrivateKey opened = privateKey(key, keyPassword);
        if (!belong(shown.getFirst(), opened)) {
            throw new IllegalArgumentException(
                    "The private key is not the client certificate's. The certificate itself comes first, before its intermediates.");
        }
        return new CertificateMaterial(trusted, shown, opened);
    }

    /** Stored certificates without the key, which only a connection opens. */
    static CertificateMaterial certificatesOf(String authorities, String chain) {
        return new CertificateMaterial(
                blank(authorities) ? List.of() : certificates("authorities' certificates", authorities),
                blank(chain) ? List.of() : certificates("client certificate", chain),
                null);
    }

    private static List<X509Certificate> certificates(String what, String pem) {
        if (pem.contains(KEY_MARK)) {
            throw new IllegalArgumentException("The " + what + " hold a private key. Give certificates only here.");
        }
        List<X509Certificate> read;
        try {
            read = PemContent.of(pem).getCertificates();
        } catch (RuntimeException e) {
            read = List.of();
        }
        if (read == null || read.isEmpty()) {
            throw new IllegalArgumentException(
                    "The " + what + " are not readable PEM: they need -----BEGIN CERTIFICATE-----.");
        }
        if (read.size() > MAX_CERTIFICATES) {
            throw new IllegalArgumentException("The " + what + " are more than " + MAX_CERTIFICATES + ".");
        }
        return read;
    }

    private static String withoutKeys(String pem) {
        String certificates = KEY_BLOCK.matcher(pem).replaceAll("");
        if (certificates.contains(KEY_MARK)) {
            throw new IllegalArgumentException("The private key in the client certificate's file is cut off.");
        }
        return certificates;
    }

    private static PrivateKey privateKey(String pem, String password) {
        PrivateKey read;
        try {
            read = PemContent.of(pem).getPrivateKey(blank(password) ? null : password);
        } catch (RuntimeException e) {
            read = null;
        }
        if (read == null) {
            throw new IllegalArgumentException(
                    "The private key is not readable. It needs to be PEM, and an encrypted one needs its password."
                            + " \"openssl pkcs8 -topk8\" converts other forms.");
        }
        return read;
    }

    /** Whether the key signs what the certificate verifies. */
    private static boolean belong(X509Certificate certificate, PrivateKey key) {
        String algorithm =
                switch (key.getAlgorithm()) {
                    case "RSA" -> "SHA256withRSA";
                    case "EC" -> "SHA256withECDSA";
                    case "RSASSA-PSS" -> null;
                    default -> key.getAlgorithm();
                };
        if (algorithm == null) {
            return certificate.getPublicKey().getAlgorithm().equals(key.getAlgorithm());
        }
        try {
            Signature signer = Signature.getInstance(algorithm);
            signer.initSign(key);
            signer.update(PROOF);
            byte[] signature = signer.sign();
            signer.initVerify(certificate.getPublicKey());
            signer.update(PROOF);
            return signer.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    SslBundle bundle() {
        return SslBundle.of(new PemSslStoreBundle(
                chain.isEmpty() ? null : PemSslStore.of(chain, key),
                authorities.isEmpty() ? null : PemSslStore.of(authorities, null)));
    }

    String authoritiesPem() {
        return authorities.isEmpty() ? null : pem(authorities);
    }

    String chainPem() {
        return chain.isEmpty() ? null : pem(chain);
    }

    /** The key as unencrypted PKCS#8, to be sealed. */
    String keyPem() {
        return key == null ? null : block("PRIVATE KEY", key.getEncoded());
    }

    List<Facts> authorityFacts() {
        return authorities.stream().map(CertificateMaterial::facts).toList();
    }

    Optional<Facts> clientFacts() {
        return chain.stream().findFirst().map(CertificateMaterial::facts);
    }

    /** When the first of its certificates ends. */
    Instant expiresAt() {
        return Stream.concat(authorities.stream(), chain.stream())
                .map(c -> c.getNotAfter().toInstant())
                .min(Instant::compareTo)
                .orElseThrow();
    }

    private static Facts facts(X509Certificate c) {
        try {
            String fingerprint = HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(c.getEncoded()));
            return new Facts(
                    c.getSubjectX500Principal().getName(),
                    c.getIssuerX500Principal().getName(),
                    c.getNotAfter().toInstant(),
                    fingerprint);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("A certificate that was read cannot be written", e);
        }
    }

    private static String pem(List<X509Certificate> certificates) {
        StringBuilder text = new StringBuilder();
        for (X509Certificate certificate : certificates) {
            try {
                text.append(block("CERTIFICATE", certificate.getEncoded()));
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("A certificate that was read cannot be written", e);
            }
        }
        return text.toString();
    }

    private static String block(String type, byte[] der) {
        String body = Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(der);
        return "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n";
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    @Override
    public String toString() {
        return "CertificateMaterial[authorities=" + authorities.size() + ", chain=" + chain.size() + "]";
    }
}
