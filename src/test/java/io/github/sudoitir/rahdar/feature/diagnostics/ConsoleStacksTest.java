package io.github.sudoitir.rahdar.feature.diagnostics;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Mapping a reported stack with a real Vite source map (fixture.js.map), and never guessing (ADR-0271). */
class ConsoleStacksTest {

    private static final String ORIGIN = "https://rahdar.example";
    private final ConsoleStacks stacks = new ConsoleStacks(new JsonMapper());

    private String map(String frame) {
        List<String> lines = stacks.lines(List.of(ConsoleErrorReports.frame(frame)), ORIGIN);
        assertThat(lines).hasSize(1);
        return lines.getFirst();
    }

    @Test
    void aV8FrameOfThisBuildIsMappedToTheSourceWithItsOriginalName() {
        assertThat(map("at e (https://rahdar.example/assets/fixture.js:2:10)"))
                .isEqualTo("    at failHard (src/helper.ts:1:17)");
    }

    @Test
    void aFirefoxFrameIsMappedTheSameWay() {
        assertThat(map("t@https://rahdar.example/assets/fixture.js:6:10"))
                .isEqualTo("    at renderQueueTable (src/entry.ts:3:17)");
    }

    @Test
    void aMappingWithoutANameKeepsTheFramesOwnFunction() {
        assertThat(map("at e (https://rahdar.example/assets/fixture.js:3:8)"))
                .isEqualTo("    at e (src/helper.ts:2:13)");
        assertThat(map("at https://rahdar.example/assets/fixture.js:3:8"))
                .isEqualTo("    at <anonymous> (src/helper.ts:2:13)");
    }

    @Test
    void aFrameOfAnotherBuildIsKeptAsReceivedWithTheReason() {
        assertThat(map("at Ab (https://rahdar.example/assets/index-1d2e3f.js:1:48213)"))
                .isEqualTo(
                        "    at Ab (https://rahdar.example/assets/index-1d2e3f.js:1:48213) [not mapped: another build]");
    }

    @Test
    void anotherOriginAndAPluginRemoteAreLeftAsReceived() {
        assertThat(map("at x (https://evil.example/assets/fixture.js:2:10)"))
                .isEqualTo("    at x (https://evil.example/assets/fixture.js:2:10)");
        assertThat(map("notesView@https://rahdar.example/api/v1/plugins/acme-notes/web/remote.js:2:917"))
                .isEqualTo("    at notesView (https://rahdar.example/api/v1/plugins/acme-notes/web/remote.js:2:917)");
    }

    @Test
    void aPositionBeforeTheFirstSegmentIsNotGuessed() {
        assertThat(map("at e (https://rahdar.example/assets/fixture.js:1:5)"))
                .isEqualTo(
                        "    at e (https://rahdar.example/assets/fixture.js:1:5) [not mapped: no mapping at this position]");
    }

    @Test
    void aBrokenMapIsReportedAsUnreadable() {
        assertThat(map("at e (https://rahdar.example/assets/broken.js:1:1)"))
                .isEqualTo("    at e (https://rahdar.example/assets/broken.js:1:1) [not mapped: unreadable map]");
    }

    @Test
    void aNameWithATraversalIsNeverResolved() {
        for (String url : List.of(
                "https://rahdar.example/assets/../assets/fixture.js",
                "https://rahdar.example/assets/%2e%2e/fixture.js",
                "https://rahdar.example/assets/..%2ffixture.js",
                "https://rahdar.example/assets/...js")) {
            assertThat(map("at e (" + url + ":2:10)")).isEqualTo("    at e (" + url + ":2:10)");
        }
    }

    @Test
    void anUnparsedFrameIsKeptAsText() {
        assertThat(stacks.lines(List.of(ConsoleErrorReports.frame("at <anonymous>")), ORIGIN))
                .containsExactly("    at <anonymous>");
    }
}
