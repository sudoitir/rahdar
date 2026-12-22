package io.github.sudoitir.rahdar.kernel.security.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.sudoitir.rahdar.kernel.security.SecretProviderProperties;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.vault.authentication.TokenAuthentication;
import org.springframework.vault.client.VaultEndpoint;
import org.springframework.vault.core.VaultTemplate;
import org.springframework.vault.core.VaultVersionedKeyValueTemplate;
import org.springframework.vault.support.Versioned;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.vault.VaultContainer;

@Testcontainers
class VaultKeyProviderTest {

    private static final String TOKEN = "root-token";

    @Container
    static final VaultContainer<?> VAULT =
            new VaultContainer<>("hashicorp/vault:" + System.getProperty("vault.version", "2.2")).withVaultToken(TOKEN);

    static VaultVersionedKeyValueTemplate kv;

    @BeforeAll
    static void connect() {
        var template = new VaultTemplate(
                VaultEndpoint.from(URI.create(VAULT.getHttpHostAddress())), new TokenAuthentication(TOKEN));
        kv = new VaultVersionedKeyValueTemplate(template, "secret");
    }

    private static String b64(int fill) {
        byte[] k = new byte[32];
        Arrays.fill(k, (byte) fill);
        return Base64.getEncoder().encodeToString(k);
    }

    private static VaultKeyProvider provider(String path) {
        return new VaultKeyProvider(new SecretProviderProperties.Vault(
                VAULT.getHttpHostAddress(), "secret", path, null, "token", TOKEN, null, null, null, null));
    }

    @Test
    void everyLiveVersionIsAKeyVersionAndTheOidcSecretComesFromTheLatest() {
        kv.put("two-versions", Map.of("kek", b64(1)));
        kv.put("two-versions", Map.of("kek", b64(2), "oidc-client-secret", "s3cret"));

        var provider = provider("two-versions");

        assertThat(provider.load().keys()).containsOnlyKeys(1, 2);
        assertThat(provider.secret("oidc-client-secret")).contains("s3cret");
        assertThat(provider.secret("absent")).isEmpty();
    }

    @Test
    void theOidcSecretComesFromItsOwnPathWhenSet() {
        kv.put("keys-only", Map.of("kek", b64(1)));
        kv.put("oidc-only", Map.of("oidc-client-secret", "own-path"));
        var provider = new VaultKeyProvider(new SecretProviderProperties.Vault(
                VAULT.getHttpHostAddress(),
                "secret",
                "keys-only",
                "oidc-only",
                "token",
                TOKEN,
                null,
                null,
                null,
                null));

        assertThat(provider.load().keys()).containsOnlyKeys(1);
        assertThat(provider.secret("oidc-client-secret")).contains("own-path");
        provider.destroy();
    }

    @Test
    void aDestroyedVersionIsNotAKeyVersion() {
        kv.put("destroyed", Map.of("kek", b64(1)));
        kv.put("destroyed", Map.of("kek", b64(2)));
        kv.destroy("destroyed", Versioned.Version.from(1));

        assertThat(provider("destroyed").load().keys()).containsOnlyKeys(2);
    }

    @Test
    void aMissingPathFailsNamingVaultAndThePath() {
        var provider = provider("nothing/here");

        assertThatThrownBy(provider::load)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("'vault'")
                .hasMessageContaining("nothing/here")
                .hasMessageNotContaining(TOKEN);
    }

    @Test
    void aDeniedTokenFailsWithoutRevealingIt() {
        var denied = new VaultKeyProvider(new SecretProviderProperties.Vault(
                VAULT.getHttpHostAddress(),
                "secret",
                "two-versions",
                null,
                "token",
                "wrong-token",
                null,
                null,
                null,
                null));

        assertThatThrownBy(denied::load)
                .hasMessageContaining("'vault'")
                .hasMessageContaining("two-versions")
                .hasMessageNotContaining("wrong-token");
    }

    private static String vault(String... args) throws Exception {
        String[] command = new String[args.length + 1];
        command[0] = "vault";
        System.arraycopy(args, 0, command, 1, args.length);
        ExecResult result = VAULT.execInContainer(command);
        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        return result.getStdout().trim();
    }

    @Test
    void anAppRoleSignsInReadsTheKeyAndItsTokenIsRevokedOnShutdown() throws Exception {
        kv.put("by-role", Map.of("kek", b64(3)));
        vault("auth", "enable", "approle");
        VAULT.execInContainer(
                "sh",
                "-c",
                "echo 'path \"secret/*\" { capabilities = [\"read\", \"list\"] }' | vault policy write keys -");
        vault("write", "auth/approle/role/console", "token_policies=keys", "token_ttl=10m");
        String roleId = vault("read", "-field=role_id", "auth/approle/role/console/role-id");
        String secretId = vault("write", "-f", "-field=secret_id", "auth/approle/role/console/secret-id");
        int before = tokens();
        var provider = new VaultKeyProvider(new SecretProviderProperties.Vault(
                VAULT.getHttpHostAddress(), "secret", "by-role", null, "approle", null, roleId, secretId, null, null));

        assertThat(provider.load().keys()).containsOnlyKeys(1);
        assertThat(provider.secret("absent")).isEmpty();
        assertThat(tokens()).as("both calls share one session").isEqualTo(before + 1);

        provider.destroy();
        assertThat(tokens()).as("the session's token is revoked").isEqualTo(before);
    }

    private static int tokens() throws Exception {
        return (int) vault("list", "-format=json", "auth/token/accessors")
                .lines()
                .filter(l -> l.contains("\""))
                .count();
    }

    @Test
    void kubernetesSignsInWithTheServiceAccountTokenAndTheRole(@TempDir Path dir) throws Exception {
        Path jwt = Files.writeString(dir.resolve("token"), "service-account-jwt\n");
        List<String> logins = new CopyOnWriteArrayList<>();
        HttpServer stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        stub.createContext("/", exchange -> {
            logins.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(403, -1);
            exchange.close();
        });
        stub.start();
        try {
            var provider = new VaultKeyProvider(new SecretProviderProperties.Vault(
                    "http://127.0.0.1:" + stub.getAddress().getPort(),
                    "secret",
                    "any",
                    null,
                    "kubernetes",
                    null,
                    null,
                    null,
                    "console",
                    jwt.toString()));

            assertThatThrownBy(provider::load)
                    .hasMessageContaining("'vault'")
                    .hasMessageNotContaining("service-account-jwt");
            assertThat(logins.getFirst())
                    .startsWith("POST /v1/auth/kubernetes/login")
                    .contains("\"role\":\"console\"")
                    .contains("\"jwt\":\"service-account-jwt\"");
        } finally {
            stub.stop(0);
        }
    }

    @Test
    void anUnreachableVaultFailsNamingVault() {
        var unreachable = new VaultKeyProvider(new SecretProviderProperties.Vault(
                "http://127.0.0.1:1", "secret", "any", null, "token", TOKEN, null, null, null, null));

        assertThatThrownBy(unreachable::load).hasMessageContaining("'vault'").hasMessageContaining("any");
    }
}
