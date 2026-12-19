package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.HexFormat;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The cursor that lets an operator load the next rows of a search that stopped at its row cap. It is sealed with the
 * instance's secret key and bound to the operator and the exact text of the search, so it is opaque, cannot be
 * edited, and cannot be carried to another search or another user. Any replica can open one.
 */
@Component
@RequiredArgsConstructor
public class SearchCursors {

    private final SecretVault vault;

    /** A cursor that continues {@code query} for {@code owner} after the first {@code delivered} rows. */
    public String issue(String owner, String query, long delivered) {
        byte[] blob = vault.seal(aad(owner, query), Long.toString(delivered));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(blob);
    }

    /**
     * The rows already delivered.
     *
     * @throws InvalidCursorException when the cursor is not one this instance issued to this operator for this text
     */
    public long redeem(String owner, String query, String cursor) {
        try {
            byte[] blob = Base64.getUrlDecoder().decode(cursor);
            long delivered = Long.parseLong(vault.open(aad(owner, query), blob));
            if (delivered < 0) {
                throw new InvalidCursorException();
            }
            return delivered;
        } catch (IllegalArgumentException | SecretVault.SecretDecryptException e) {
            throw new InvalidCursorException();
        }
    }

    private static String aad(String owner, String query) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(query.getBytes(StandardCharsets.UTF_8));
            return "sql-cursor:" + owner + ":" + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
