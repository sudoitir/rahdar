package io.github.sudoitir.rahdar.platform.outbound;

import java.nio.file.Path;
import java.security.KeyStore;

/** A key and its own certificate for one host, made with {@code keytool} for each run. */
final class TestIdentity {

    static final char[] PASSWORD = "changeit".toCharArray();

    private TestIdentity() {}

    /** The key is one entry and the certificate, which is its own authority, another. */
    static KeyStore create(Path dir, String host) throws Exception {
        dir.toFile().mkdirs();
        String store = dir.resolve("identity.p12").toString();
        String pem = dir.resolve("identity.pem").toString();
        keytool(
                store,
                "-genkeypair",
                "-alias",
                "key",
                "-keyalg",
                "EC",
                "-validity",
                "2",
                "-dname",
                "CN=" + host,
                "-ext",
                "san=dns:" + host,
                "-ext",
                "bc:c");
        keytool(store, "-exportcert", "-rfc", "-alias", "key", "-file", pem);
        keytool(store, "-importcert", "-noprompt", "-alias", "authority", "-file", pem);
        return KeyStore.getInstance(Path.of(store).toFile(), PASSWORD);
    }

    private static void keytool(String store, String... args) throws Exception {
        String[] command = new String[args.length + 7];
        command[0] = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        System.arraycopy(args, 0, command, 1, args.length);
        String[] tail = {"-storetype", "PKCS12", "-keystore", store, "-storepass", new String(PASSWORD)};
        System.arraycopy(tail, 0, command, args.length + 1, tail.length);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes());
        if (process.waitFor() != 0) {
            throw new IllegalStateException("keytool failed: " + output);
        }
    }
}
