package io.github.sudoitir.rahdar.platform.clusters;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** An authority and one certificate for {@code localhost} it signed, made with {@code keytool} for each run. */
record TestAuthority(String authorityPem, String chainPem, String keyPem, KeyStore identity) {

    static final char[] PASSWORD = "changeit".toCharArray();

    static TestAuthority create(Path dir, String name, String algorithm) throws Exception {
        Path d = Files.createDirectories(dir.resolve(name));
        String ca = d.resolve("ca.p12").toString();
        String leaf = d.resolve("leaf.p12").toString();
        pair(ca, "ca", "CN=Test CA " + name, algorithm, "-ext", "bc:c");
        pair(leaf, "leaf", "CN=localhost", algorithm);
        String caPem = d.resolve("ca.pem").toString();
        String csr = d.resolve("leaf.csr").toString();
        String leafPem = d.resolve("leaf.pem").toString();
        keytool(ca, "-exportcert", "-rfc", "-alias", "ca", "-file", caPem);
        keytool(leaf, "-certreq", "-alias", "leaf", "-file", csr);
        keytool(
                ca,
                "-gencert",
                "-rfc",
                "-alias",
                "ca",
                "-infile",
                csr,
                "-outfile",
                leafPem,
                "-validity",
                "2",
                "-ext",
                "san=dns:localhost,ip:127.0.0.1");
        keytool(leaf, "-importcert", "-noprompt", "-alias", "ca", "-file", caPem);
        keytool(leaf, "-importcert", "-noprompt", "-alias", "leaf", "-file", leafPem);
        KeyStore identity = KeyStore.getInstance(Path.of(leaf).toFile(), PASSWORD);
        PrivateKey key = (PrivateKey) identity.getKey("leaf", PASSWORD);
        X509Certificate certificate = (X509Certificate) identity.getCertificate("leaf");
        return new TestAuthority(
                Files.readString(Path.of(caPem)),
                pem("CERTIFICATE", certificate.getEncoded()),
                pem("PRIVATE KEY", key.getEncoded()),
                identity);
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
                + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(der) + "\n-----END " + type + "-----\n";
    }

    private static void pair(String store, String alias, String subject, String algorithm, String... more)
            throws Exception {
        List<String> args = new ArrayList<>(
                List.of("-genkeypair", "-alias", alias, "-keyalg", algorithm, "-validity", "2", "-dname", subject));
        args.addAll(List.of(more));
        keytool(store, args.toArray(String[]::new));
    }

    private static void keytool(String store, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(args));
        command.addAll(List.of("-storetype", "PKCS12", "-keystore", store, "-storepass", new String(PASSWORD)));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        if (process.waitFor() != 0) {
            throw new IllegalStateException("keytool " + args[0] + " failed: " + output);
        }
    }
}
