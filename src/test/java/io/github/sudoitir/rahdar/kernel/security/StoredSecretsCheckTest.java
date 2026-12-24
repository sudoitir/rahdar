package io.github.sudoitir.rahdar.kernel.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class StoredSecretsCheckTest {

    private static final SecretKey OURS = key(1);
    private static final SecretKey ANOTHER = key(2);

    private final Blobs blobs = new Blobs();

    @Test
    void anEmptyDatabaseTakesAnyKey() {
        assertThatCode(() -> start(Map.of(1, ANOTHER), false)).doesNotThrowAnyException();
    }

    @Test
    void theRightKeyStarts() {
        blobs.add(1, OURS);
        assertThatCode(() -> start(Map.of(1, OURS), false)).doesNotThrowAnyException();
    }

    @Test
    void anotherKeyUnderTheSameVersionIsRefusedAndSaysWhatToDo() {
        blobs.add(1, OURS);
        blobs.add(1, OURS);
        assertThatThrownBy(() -> start(Map.of(1, ANOTHER), false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Key version 1")
                .hasMessageContaining("RAHDAR_SECRETS_START_WITHOUT_STORED");
    }

    @Test
    void whoHasLostTheKeyCanStartWithoutIt() {
        blobs.add(1, OURS);
        assertThatCode(() -> start(Map.of(1, ANOTHER), true)).doesNotThrowAnyException();
    }

    @Test
    void anInstallationThatEnteredItsSecretsAgainAfterALostKeyGoesOnStarting() {
        blobs.add(1, OURS);
        blobs.add(1, ANOTHER);
        assertThatCode(() -> start(Map.of(1, ANOTHER), false)).doesNotThrowAnyException();
    }

    @Test
    void oneVersionThatOpensIsEnough() {
        blobs.add(1, OURS);
        blobs.add(2, ANOTHER);
        assertThatCode(() -> start(Map.of(1, ANOTHER, 2, ANOTHER), false)).doesNotThrowAnyException();
    }

    @Test
    void withoutBrokerCredentialsAnotherKeyIsReportedAndStarts() {
        blobs.reachesBrokers = false;
        blobs.add(1, OURS);
        assertThatCode(() -> start(Map.of(1, ANOTHER), false)).doesNotThrowAnyException();
    }

    private void start(Map<Integer, SecretKey> keys, boolean startWithoutStored) {
        SecretRotations rotations = mock(SecretRotations.class);
        when(rotations.status())
                .thenReturn(new SecretRotations.Status(
                        "env", 1, List.of(), List.of(), blobs.countByVersion(), Optional.empty()));
        new StoredSecretsCheck(
                        List.of(blobs),
                        vault(keys),
                        rotations,
                        new SecretProviderProperties("env", null, null, null, startWithoutStored))
                .afterSingletonsInstantiated();
    }

    private static SecretVault vault(Map<Integer, SecretKey> keys) {
        KeyProvider provider = mock(KeyProvider.class);
        when(provider.name()).thenReturn("env");
        when(provider.load()).thenReturn(new Keyring(new TreeMap<>(keys)));
        SecretKeyState state = mock(SecretKeyState.class);
        when(state.currentOrInit(anyInt())).thenAnswer(call -> call.getArgument(0));
        return new SecretVault(provider, state, Clock.systemUTC());
    }

    private static SecretKey key(int fill) {
        byte[] bytes = new byte[Keyring.KEY_BYTES];
        Arrays.fill(bytes, (byte) fill);
        return new SecretKeySpec(bytes, "AES");
    }

    private static final class Blobs implements SealedStore {

        private final List<byte[]> sealed = new ArrayList<>();
        private boolean reachesBrokers = true;

        @Override
        public boolean reachesBrokers() {
            return reachesBrokers;
        }

        void add(int version, SecretKey key) {
            sealed.add(vault(Map.of(version, key)).seal("row", "a secret"));
        }

        @Override
        public List<byte[]> sample(int version, int limit) {
            return sealed.stream()
                    .filter(blob -> SecretVault.kekVersion(blob) == version)
                    .limit(limit)
                    .map(blob -> Arrays.copyOf(blob, SecretVault.MIN_BLOB_BYTES))
                    .toList();
        }

        @Override
        public String name() {
            return "blobs";
        }

        @Override
        public long countBelow(int version) {
            return 0;
        }

        @Override
        public Batch rewrapBatch(Object after, int targetVersion, int limit, UnaryOperator<byte[]> rewrap) {
            return new Batch(0, null);
        }

        @Override
        public Map<Integer, Long> countByVersion() {
            Map<Integer, Long> counts = new TreeMap<>();
            sealed.forEach(blob -> counts.merge(SecretVault.kekVersion(blob), 1L, Long::sum));
            return counts;
        }
    }
}
