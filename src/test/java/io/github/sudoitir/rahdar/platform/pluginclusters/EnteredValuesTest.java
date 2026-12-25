package io.github.sudoitir.rahdar.platform.pluginclusters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.ClusterKind;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.Field;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.Option;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.ShowWhen;
import io.github.sudoitir.rahdar.platform.pluginclusters.EnteredValues.Read;
import io.github.sudoitir.rahdar.platform.pluginclusters.InvalidClusterException.Mistake;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class EnteredValuesTest {

    private static final String ADDRESS = "https://service.example.com";

    private static Field field(String name, String type, boolean required, Object byDefault, ShowWhen showWhen) {
        return new Field(name, name, type, required, null, byDefault, null, false, showWhen);
    }

    private static final ClusterKind KIND = new ClusterKind(
            "acme:service",
            "Service",
            "Services",
            null,
            null,
            1,
            30,
            List.of("none", "basic", "api-key", "oauth2-client-credentials"),
            false,
            List.of(
                    field("address", "url", true, null, null),
                    field("limit", "number", false, 5, null),
                    field("wait", "duration", false, null, null),
                    field("extra", "json", false, null, null),
                    new Field(
                            "mode",
                            "Mode",
                            "select",
                            false,
                            List.of(new Option("a", "A"), new Option("b", "B")),
                            null,
                            null,
                            false,
                            null),
                    field("proxied", "boolean", false, null, null),
                    field("proxy", "url", true, null, new ShowWhen("proxied", true)),
                    new Field("salt", "Salt", "text", false, null, null, null, true, null)));

    private static ClusterConfig read(
            String auth, Map<String, Object> values, Map<String, String> secrets, ClusterConfig before) {
        return EnteredValues.read(JsonMapper.shared(), KIND, auth, values, secrets, before, false)
                .config();
    }

    private static List<String> mistakes(
            String auth, Map<String, Object> values, Map<String, String> secrets, ClusterConfig before) {
        InvalidClusterException e =
                catchThrowableOfType(InvalidClusterException.class, () -> read(auth, values, secrets, before));
        assertThat(e).as("nothing was wrong").isNotNull();
        return e.mistakes().stream().map(Mistake::field).toList();
    }

    @Test
    void whatIsNotEnteredTakesItsDefault() {
        ClusterConfig config = read("none", Map.of("address", " " + ADDRESS + " "), Map.of(), null);
        assertThat(config.text("address")).isEqualTo(ADDRESS);
        assertThat(config.number("limit").intValue()).isEqualTo(5);
        assertThat(config.values()).containsEntry("proxied", false).doesNotContainKeys("wait", "proxy");
    }

    @Test
    void aFieldThatIsNotShownIsNeitherAskedForNorKept() {
        assertThat(read("none", Map.of("address", ADDRESS, "proxy", "https://p"), Map.of(), null)
                        .values())
                .doesNotContainKey("proxy");
        assertThat(mistakes("none", Map.of("address", ADDRESS, "proxied", true), Map.of(), null))
                .containsExactly("proxy");
    }

    @Test
    void everyMistakeIsNamedAtOnce() {
        assertThat(mistakes(
                        "basic",
                        Map.of("limit", "many", "wait", "soon", "extra", "{", "mode", "c", "salt", "x", "other", 1),
                        Map.of("address", "x"),
                        null))
                .containsExactlyInAnyOrder(
                        "auth.username",
                        "auth.password",
                        "address",
                        "address",
                        "limit",
                        "wait",
                        "extra",
                        "mode",
                        "salt",
                        "other");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "service.example.com",
                "/path",
                "https://",
                "https://user:pass@service.example.com",
                "https://a\r\nHost: b",
                "not an address"
            })
    void anAddressIsAWholeOneWithoutAnAccount(String address) {
        assertThat(mistakes("none", Map.of("address", address), Map.of(), null)).containsExactly("address");
    }

    @Test
    void aSignInCannotAddAHeaderOfItsOwn() {
        assertThat(mistakes(
                        "api-key",
                        Map.of("address", ADDRESS, "auth.header", "X: y"),
                        Map.of("auth.key", "a\r\nX-Admin: 1"),
                        null))
                .containsExactlyInAnyOrder("auth.header", "auth.key");
    }

    @Test
    void aSignInTheKindDoesNotTakeIsRefused() {
        assertThat(mistakes("bearer", Map.of("address", ADDRESS), Map.of(), null))
                .containsExactly("authType");
    }

    private static final ClusterConfig STORED = ClusterConfig.of(
            Map.of("address", ADDRESS, "auth.username", "rahdar"), Map.of("auth.password", "hunter2", "salt", "s"));

    private static Map<String, Object> at(String address) {
        return Map.of("address", address, "auth.username", "rahdar");
    }

    @Test
    void anEditKeepsTheSecretsItDoesNotName() {
        assertThat(read("basic", at(ADDRESS + "/api"), Map.of(), STORED).secrets())
                .isEqualTo(STORED.secrets());
        assertThat(read("basic", at(ADDRESS), Map.of("auth.password", "new"), STORED)
                        .secrets())
                .isEqualTo(Map.of("auth.password", "new", "salt", "s"));
        Map<String, String> without = new HashMap<>();
        without.put("salt", null);
        assertThat(read("basic", at(ADDRESS), without, STORED).secrets()).isEqualTo(Map.of("auth.password", "hunter2"));
    }

    @ParameterizedTest
    @CsvSource({
        "https://evil.example.com",
        "http://service.example.com",
        "https://service.example.com:8443",
        "https://service.example.com.evil.example"
    })
    void aStoredSecretIsNotSentToAnotherServer(String address) {
        assertThat(mistakes("basic", at(address), Map.of(), STORED)).containsExactly("auth.password", "salt");
        assertThat(read("basic", at(address), Map.of("auth.password", "p", "salt", "t"), STORED)
                        .secrets())
                .isEqualTo(Map.of("auth.password", "p", "salt", "t"));
    }

    @Test
    void theSameServerWrittenAnotherWayIsTheSame() {
        assertThat(read("basic", at("HTTPS://Service.example.com:443/x"), Map.of(), STORED)
                        .secrets())
                .isEqualTo(STORED.secrets());
    }

    @Test
    void anotherSignInForgetsTheSecretsOfTheLast() {
        assertThat(read("none", Map.of("address", ADDRESS), Map.of(), STORED).secrets())
                .isEqualTo(Map.of("salt", "s"));
    }

    private static Read of(
            List<Field> fields, Map<String, Object> values, Map<String, String> secrets, ClusterConfig b) {
        return of("basic", fields, values, secrets, b, false);
    }

    private static Read of(
            String auth,
            List<Field> fields,
            Map<String, Object> values,
            Map<String, String> secrets,
            ClusterConfig b,
            boolean lost) {
        ClusterKind kind = new ClusterKind("acme:x", "X", "Xs", null, null, 1, 30, List.of(auth), false, fields);
        return EnteredValues.read(JsonMapper.shared(), kind, auth, values, secrets, b, lost);
    }

    private static final Map<String, String> RIGHT = Map.of("auth.password", "right");

    private static Map<String, Object> with(String field, Object value) {
        return Map.of("auth.username", "rahdar", field, value);
    }

    @Test
    void aNewHostAsksForTheSecretAgainAndOneLessDoesNot() {
        List<Field> fields = List.of(field("nodes", "hosts", true, null, null));
        Read two = of(fields, with("nodes", "a:9092, B:9092"), RIGHT, null);
        assertThat(two.addresses()).containsEntry("nodes", List.of("a:9092", "B:9092"));

        assertThat(of(fields, with("nodes", "b:9092"), Map.of(), two.config())
                        .config()
                        .secret("auth.password"))
                .isEqualTo("right");
        for (String other : List.of("a:9092,evil:9092", "a:9093", "a")) {
            Map<String, Object> moved = with("nodes", other);
            assertThatThrownBy(() -> of(fields, moved, Map.of(), two.config()))
                    .as(other)
                    .isInstanceOf(InvalidClusterException.class);
        }
    }

    @Test
    void aHostIsNotAnythingElse() {
        List<Field> fields = List.of(field("nodes", "hosts", true, null, null));
        assertThat(of(fields, with("nodes", "[::1]:9092,db_1.internal"), RIGHT, null)
                        .addresses())
                .hasSize(1);
        for (String wrong : List.of("a:99999", "http://a", "a,,b", "a/b", "me@a:1", "a b")) {
            Map<String, Object> entered = with("nodes", wrong);
            assertThatThrownBy(() -> of(fields, entered, RIGHT, null))
                    .as(wrong)
                    .isInstanceOf(InvalidClusterException.class);
        }
    }

    @Test
    void theAddressOfTheSignInIsNotTheServerOfTheKind() {
        String auth = "oauth2-client-credentials";
        List<Field> fields =
                List.of(field("server", "text", true, null, null), field("address", "url", false, null, null));
        Map<String, Object> entered =
                Map.of("server", "db:5432", "auth.tokenUrl", "https://login.example.com", "auth.clientId", "rahdar");
        Read before = of(auth, fields, entered, Map.of("auth.clientSecret", "right"), null, false);
        assertThat(EnteredValues.namesItsServer(before.addresses())).isFalse();

        for (String field : List.of("server", "auth.tokenUrl")) {
            Map<String, Object> moved = new HashMap<>(entered);
            moved.put(field, "https://evil.example.com");
            assertThatThrownBy(() -> of(auth, fields, moved, Map.of(), before.config(), false))
                    .as(field)
                    .isInstanceOf(InvalidClusterException.class);
        }
    }

    @Test
    void aSecretThatCannotBeOpenedIsNotDroppedUnseen() {
        List<Field> fields = List.of(
                field("address", "url", true, null, null),
                new Field("salt", "Salt", "text", false, null, null, null, true, null));
        Map<String, Object> entered = with("address", ADDRESS);
        ClusterConfig before = ClusterConfig.of(entered, Map.of());
        InvalidClusterException e = catchThrowableOfType(
                InvalidClusterException.class, () -> of("basic", fields, entered, RIGHT, before, true));
        assertThat(e.mistakes()).extracting(Mistake::field).containsExactly("salt");

        Map<String, String> without = new HashMap<>(RIGHT);
        without.put("salt", "");
        assertThat(of("basic", fields, entered, without, before, true).config().secrets())
                .isEqualTo(RIGHT);
    }

    @ParameterizedTest
    @CsvSource({
        "a:9092, A.:09092",
        "a, a.",
        "[::1]:9092, [::1]:09092",
        "https://a.example.com, https://A.example.com.:443"
    })
    void oneServerIsCountedOnceHoweverItIsWritten(String one, String other) {
        assertThat(EnteredValues.origin(other)).isEqualTo(EnteredValues.origin(one));
    }

    @Test
    void aServerInATextFieldAsksForTheSecretAgainToo() {
        List<Field> fields = List.of(field("server", "text", true, null, null));
        ClusterConfig before =
                of(fields, with("server", "db:5432"), RIGHT, null).config();
        assertThat(of(fields, with("server", "db:5432"), Map.of(), before)
                        .config()
                        .secret("auth.password"))
                .isEqualTo("right");
        Map<String, Object> moved = with("server", "evil:5432");
        assertThatThrownBy(() -> of(fields, moved, Map.of(), before)).isInstanceOf(InvalidClusterException.class);
    }
}
