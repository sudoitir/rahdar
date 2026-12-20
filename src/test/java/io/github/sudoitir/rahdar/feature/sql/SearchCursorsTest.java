package io.github.sudoitir.rahdar.feature.sql;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.github.sudoitir.rahdar.kernel.security.SecretVault;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SearchCursorsTest {

    private final SecretVault vault = mock(SecretVault.class);
    private static final Instant NOW = Instant.parse("2026-12-19T10:00:00Z");
    private static final Duration TTL = Duration.ofMinutes(15);

    private static final UUID A = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private static final UUID B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID N = UUID.fromString("00000000-0000-0000-0000-0000000000f1");
    private static final SearchCursors.Continuation AT = new SearchCursors.Continuation(
            Map.of(A + "/" + N, 1_200L, B + "/" + N, 800L), NOW.minusSeconds(30).toEpochMilli());

    private final SearchCursors cursors = cursorsAt(NOW);

    private SearchCursors cursorsAt(Instant now) {
        SqlProperties properties = mock(SqlProperties.class);
        when(properties.cursorTtl()).thenReturn(TTL);
        return new SearchCursors(vault, properties, Clock.fixed(now, ZoneOffset.UTC));
    }

    /** A vault whose blob is the aad and the text together, so a different aad cannot open it. */
    private void sealedWithItsAad() {
        when(vault.seal(anyString(), anyString())).thenAnswer(call -> {
            String aad = call.getArgument(0);
            String text = call.getArgument(1);
            return (aad + "|" + text).getBytes(StandardCharsets.UTF_8);
        });
        when(vault.open(anyString(), any())).thenAnswer(call -> {
            String aad = call.getArgument(0);
            String blob = new String((byte[]) call.getArgument(1), StandardCharsets.UTF_8);
            if (!blob.startsWith(aad + "|")) {
                throw mock(SecretVault.SecretDecryptException.class);
            }
            return blob.substring(aad.length() + 1);
        });
    }

    @Test
    void aCursorContinuesTheSameSearchForTheSameOperator() {
        sealedWithItsAad();

        String cursor = cursors.issue("ana", "SELECT * FROM q", AT);

        assertThat(cursors.redeem("ana", "SELECT * FROM q", cursor)).isEqualTo(AT);
    }

    @Test
    void aCursorHoldsEachClustersCountAndTheInstantTheFirstRunTookAsNow() {
        sealedWithItsAad();

        var at = cursors.redeem("ana", "SELECT * FROM q", cursors.issue("ana", "SELECT * FROM q", AT));

        assertThat(at.delivered()).containsEntry(A + "/" + N, 1_200L).containsEntry(B + "/" + N, 800L);
        assertThat(at.total()).isEqualTo(2_000);
        assertThat(at.pinnedAt()).isEqualTo(NOW.minusSeconds(30).toEpochMilli());
    }

    @Test
    void aCursorIsRefusedOnceItsTimeToLiveHasPassedAndAcceptedUntilThen() {
        sealedWithItsAad();
        String cursor = cursors.issue("ana", "SELECT * FROM q", AT);

        assertThat(cursorsAt(NOW.plus(TTL)).redeem("ana", "SELECT * FROM q", cursor))
                .isEqualTo(AT);
        assertThatThrownBy(() -> cursorsAt(NOW.plus(TTL).plusMillis(1)).redeem("ana", "SELECT * FROM q", cursor))
                .isInstanceOf(InvalidCursorException.class);
    }

    @Test
    void aCursorIsRefusedForAnotherOperatorAnotherSearchOrAnEditedValue() {
        sealedWithItsAad();
        String cursor = cursors.issue("ana", "SELECT * FROM q", AT);
        String edited = Base64.getUrlEncoder().withoutPadding().encodeToString("x".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> cursors.redeem("bo", "SELECT * FROM q", cursor))
                .isInstanceOf(InvalidCursorException.class);
        assertThatThrownBy(() -> cursors.redeem("ana", "SELECT * FROM other", cursor))
                .isInstanceOf(InvalidCursorException.class);
        assertThatThrownBy(() -> cursors.redeem("ana", "SELECT * FROM q", edited))
                .isInstanceOf(InvalidCursorException.class);
        assertThatThrownBy(() -> cursors.redeem("ana", "SELECT * FROM q", "!!not base64!!"))
                .isInstanceOf(InvalidCursorException.class);
    }
}
