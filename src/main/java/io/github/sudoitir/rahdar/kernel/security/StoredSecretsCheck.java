package io.github.sudoitir.rahdar.kernel.security;

import java.util.List;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Says at startup that the key is not the one the stored secrets were sealed with. A key has a version and nothing in
 * it names its bytes, so after a restore with another key everything looked well until each broker, channel and
 * sign-in failed on its own, and what was stored meanwhile was sealed with the wrong key.
 *
 * <p>Startup is refused only when not one stored secret opens and broker credentials are among them: such an installation
 * reaches no broker. Anything less is reported, so that one that runs goes on running: it may once have lost its key,
 * entered what it needs again and still hold what it does not.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class StoredSecretsCheck implements SmartInitializingSingleton {

    /** Of each store and version. The first that opens ends the search, so a healthy installation reads very few. */
    private static final int SAMPLE = 100;

    private final List<SealedStore> stores;
    private final SecretVault vault;
    private final SecretRotations rotations;
    private final SecretProviderProperties properties;

    @Override
    public void afterSingletonsInstantiated() {
        TreeSet<Integer> opened = new TreeSet<>();
        TreeSet<Integer> shut = new TreeSet<>();
        boolean brokers = false;
        for (int version : rotations.status().countsByVersion().keySet()) {
            if (vault.keyring().get(version).isEmpty()) {
                continue; // SecretRotations has reported it
            }
            boolean stored = false;
            boolean opens = false;
            for (SealedStore store : stores) {
                List<byte[]> blobs = store.sample(version, SAMPLE);
                stored |= !blobs.isEmpty();
                brokers |= store.reachesBrokers() && !blobs.isEmpty();
                opens = blobs.stream().anyMatch(vault::unwraps);
                if (opens) {
                    break;
                }
            }
            if (opens) {
                opened.add(version);
            } else if (stored) {
                shut.add(version);
            }
        }
        if (shut.isEmpty()) {
            return;
        }
        String wrong = "Key version %s of secret provider '%s' is not the key that the stored secrets were sealed with"
                .formatted(shut.size() == 1 ? shut.first().toString() : shut.toString(), vault.providerName());
        if (!opened.isEmpty() || !brokers || properties.startWithoutStored()) {
            log.error("{}: they cannot be opened, and have to be entered again unless that key is restored.", wrong);
            return;
        }
        throw new IllegalStateException(wrong
                + ", so no broker could be reached. Start with the key this database was"
                + " used with. If that key is lost for good, set RAHDAR_SECRETS_START_WITHOUT_STORED=true and enter"
                + " every secret again.");
    }
}
