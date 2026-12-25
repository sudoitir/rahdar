package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.sudoitir.rahdar.kernel.plugin.internal.runtime.PluginRuntime;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;

/** Clusters of a kind that a real plugin jar adds, with a real HTTP service behind them. */
class PluginClusterRuntimeIntegrationTest extends PluginClusterTestBase {

    private void awaitHealth(String health) {
        await().atMost(SOON).untilAsserted(() -> assertThat(state()).containsEntry("health", health));
    }

    private int count(String what) {
        return Integer.getInteger(id + "." + what, 0);
    }

    @Test
    void itIsLookedAtWithTheSignInTheOperatorChose() throws Exception {
        activate("1.0.0", true, "");
        awaitHealth("OK");

        assertThat(state()).containsEntry("version", "4.2").containsEntry("cause", null);
        assertThat(state().get("facts").toString()).contains("Greeting", "hello");
        assertThat(count("opened")).as("one client serves every look").isEqualTo(1);
    }

    @Test
    void oneThatDoesNotAnswerKeepsWhatIsKnownOfItAndSaysWhy() throws Exception {
        activate("1.0.0", true, "");
        awaitHealth("OK");
        service.stop(0);
        awaitHealth("UNREACHABLE");

        assertThat(state()).containsEntry("version", "4.2");
        assertThat(state().get("cause").toString()).doesNotContain("right").isNotBlank();
        assertThat(state().get("last_ok_at")).isNotNull();
    }

    @Test
    void aFailureOfThePluginsOwnIsNotRepeatedToTheReader() throws Exception {
        activate("1.0.0", true, "throw new IllegalStateException(\"password=hunter2\");");
        awaitHealth("UNREACHABLE");
        assertThat(state().get("cause").toString())
                .contains("IllegalStateException")
                .doesNotContain("hunter2");
    }

    @Test
    void aChangedRegistrationGetsANewClientAndTheOldOneIsClosed() throws Exception {
        activate("1.0.0", true, "");
        awaitHealth("OK");
        accepted = "newer";
        jdbc.update(
                "UPDATE plugin_cluster SET sealed = ?, revision = revision + 1 WHERE id = ?",
                sealed(clusterId, "newer"),
                clusterId);

        await().atMost(SOON).untilAsserted(() -> {
            assertThat(count("opened")).isEqualTo(2);
            assertThat(count("closed")).isEqualTo(1);
        });
        assertThat(state()).containsEntry("health", "OK");
    }

    @Test
    void aRefusedSignInIsNotTriedAgainUntilItIsCorrected() throws Exception {
        accepted = "newer";
        activate("1.0.0", true, "");
        awaitHealth("UNREACHABLE");
        assertThat(state().get("cause").toString()).contains("refused the sign-in");
        int before = asked.get();
        Thread.sleep(4000);
        assertThat(asked).as("asking on could lock the account").hasValue(before);

        jdbc.update(
                "UPDATE plugin_cluster SET sealed = ?, revision = revision + 1 WHERE id = ?",
                sealed(clusterId, "newer"),
                clusterId);
        awaitHealth("OK");
    }

    @Test
    void aLookThatIsCutOffByTurningThePluginOffSaysNothingAboutTheCluster() throws Exception {
        PluginRuntime runtime = activate("1.0.0", true, "");
        awaitHealth("OK");
        int before = asked.get();
        CountDownLatch held = new CountDownLatch(1);
        hold = held;
        await().atMost(SOON).until(() -> asked.get() > before);

        CompletableFuture<Void> closing = CompletableFuture.runAsync(runtime::close);
        await().atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(replicas.having(ServedKinds.capability(id + ":service")))
                        .as("another replica may take it at once")
                        .isEmpty());
        service.stop(0);
        closing.join();
        held.countDown();

        assertThat(runtime.stuck()).isFalse();
        assertThat(state()).containsEntry("health", "OK");
        assertThat(count("closed")).isEqualTo(1);
    }

    @Test
    void thePluginsOwnCodeCallsWithTheSameClient() throws Exception {
        PluginRuntime runtime = activate("1.0.0", true, "");
        awaitHealth("OK");

        assertThat(ask(runtime)).isEqualTo("4.2");
        assertThat(count("opened")).isEqualTo(1);
    }

    @Test
    void anUpdateHandsOverAndOneThatFailsLeavesTheOldVersionServing() throws Exception {
        PluginRuntime first = activate("1.0.0", true, "");
        awaitHealth("OK");

        PluginRuntime second = activate("2.0.0", true, "");
        assertThat(ask(first))
                .as("the old version still runs, with its own classes")
                .isEqualTo("4.2");
        assertThat(ask(second)).isEqualTo("4.2");
        close(second);
        assertThat(ask(first)).isEqualTo("4.2");
        assertThat(replicas.having(ServedKinds.capability(id + ":service"))).contains(replicas.id());
        ownership.tick();
        assertThat(ownership.owns(clusterId)).isTrue();
    }

    @Test
    void nobodyLooksAfterItWhileThePluginIsOff() throws Exception {
        PluginRuntime runtime = activate("1.0.0", true, "");
        awaitHealth("OK");
        close(runtime);

        assertThat(count("closed")).isEqualTo(1);
        assertThat(replicas.having(ServedKinds.capability(id + ":service"))).isEmpty();
        ownership.tick();
        assertThat(ownership.owns(clusterId)).isFalse();
        assertThat(state()).as("being off says nothing about the cluster").containsEntry("health", "OK");
    }

    @Test
    void aDeclaredKindWithoutItsCodeRefusesActivation() {
        assertThatThrownBy(() -> activate("1.0.0", false, "")).hasStackTraceContaining(id + ":service");
    }
}
