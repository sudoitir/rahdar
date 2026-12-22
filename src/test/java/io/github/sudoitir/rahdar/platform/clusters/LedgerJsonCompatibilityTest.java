package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Access;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Entry;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * The ledger is stored as JSON and read by every replica, so while replicas are replaced the previous release reads
 * what this one wrote, and this one reads what the previous one wrote. The mapper is the one Spring Boot configures.
 */
class LedgerJsonCompatibilityTest {

    /** A remedy as the previous release knew it: no cause. */
    private record PreviousRemedy(
            RemedyKind kind, String text, String snippet, String mediaType, String targetVersion) {}

    /** The states the previous release knew, in the entry it reads. */
    private enum PreviousState {
        AVAILABLE,
        UNAVAILABLE,
        UNKNOWN,
        NOT_APPLICABLE
    }

    private record PreviousEntry(String id, PreviousState state, PreviousRemedy remedy) {}

    private static void withMapper(Consumer<ObjectMapper> body) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> body.accept(context.getBean(ObjectMapper.class)));
    }

    @Test
    void aRefusedFeatureIsUnavailableToThePreviousReleaseAndRefusedToThisOne() {
        withMapper(mapper -> {
            ClusterFeatureStore store = new ClusterFeatureStore(null, mapper);
            Remedy grant = new Remedy(RemedyKind.CREDENTIALS, "Grant it.", null, null, null, "account");
            Remedy plugin = new Remedy(RemedyKind.BROKER_PLUGIN, "Enable it.", null, null, null);
            List<Entry> entries = List.of(
                    entry("a", FeatureState.REFUSED, grant),
                    entry("b", FeatureState.UNAVAILABLE, plugin),
                    entry("c", FeatureState.AVAILABLE, null));

            String json = store.encoded(entries);

            List<PreviousEntry> previous = mapper.readValue(json, new TypeReference<>() {});
            assertThat(previous)
                    .extracting(PreviousEntry::state)
                    .containsExactly(PreviousState.UNAVAILABLE, PreviousState.UNAVAILABLE, PreviousState.AVAILABLE);
            assertThat(store.decoded(json)).isEqualTo(entries);
        });
    }

    private static Entry entry(String id, FeatureState state, Remedy remedy) {
        return new Entry(id, id, "messaging", Access.WRITE, state, "", remedy, List.of());
    }

    @Test
    void theNewReleaseReadsARemedyTheOldOneWroteAndTheOldOneReadsTheNewOnes() {
        withMapper(mapper -> {
            Remedy written = new Remedy(RemedyKind.CONFIGURATION, "", null, null, null, "mode");

            String json = mapper.writeValueAsString(written);
            PreviousRemedy previous = mapper.readValue(json, PreviousRemedy.class);
            Remedy fromOld = mapper.readValue(
                    "{\"kind\":\"VERSION\",\"text\":\"Upgrade\",\"snippet\":null,\"mediaType\":null,\"targetVersion\":null}",
                    Remedy.class);

            assertThat(previous.kind()).isEqualTo(RemedyKind.CONFIGURATION);
            assertThat(fromOld.kind()).isEqualTo(RemedyKind.VERSION);
            assertThat(fromOld.cause()).isNull();
        });
    }
}
