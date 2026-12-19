package io.github.sudoitir.rahdar.platform.clusters;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

/**
 * The ledger is stored as JSON and read by every replica, so while replicas are replaced the previous release reads
 * what this one wrote, and this one reads what the previous one wrote. The mapper is the one Spring Boot configures.
 */
class LedgerJsonCompatibilityTest {

    /** A remedy as the previous release knew it: no cause. */
    private record PreviousRemedy(
            RemedyKind kind, String text, String snippet, String mediaType, String targetVersion) {}

    private static void withMapper(Consumer<ObjectMapper> body) {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class))
                .run(context -> body.accept(context.getBean(ObjectMapper.class)));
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
