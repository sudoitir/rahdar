package io.github.sudoitir.rahdar.kernel.preferences;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.preferences.web.PreferenceController;
import io.github.sudoitir.rahdar.kernel.preferences.web.PreferenceViews.PreferencesRequest;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** An account's preferences against a real Postgres: merged, bounded, and one account's only. */
class PreferenceServiceIntegrationTest extends PostgresIntegrationTest {

    @Autowired
    PreferenceService preferences;

    @Autowired
    JdbcTemplate jdbc;

    private UUID ana;
    private UUID ben;

    @BeforeEach
    void users() {
        ana = user();
        ben = user();
    }

    @AfterEach
    void removeUsers() {
        jdbc.update("DELETE FROM app_user WHERE id IN (?, ?)", ana, ben);
    }

    private UUID user() {
        return jdbc.queryForObject(
                "INSERT INTO app_user (username) VALUES (?) RETURNING id", UUID.class, "pref-" + UUID.randomUUID());
    }

    @Test
    void mergesWhatIsSetAndKeepsAccountsApart() {
        preferences.put(ana, Map.of("as.table.audit", "{}", "as:density", "\"compact\""));
        preferences.put(ana, Map.of("as:density", "\"comfortable\""));
        preferences.put(ben, Map.of("as:density", "\"compact\""));

        assertThat(preferences.of(ana))
                .containsExactlyInAnyOrderEntriesOf(Map.of("as.table.audit", "{}", "as:density", "\"comfortable\""));
        assertThat(preferences.of(ben)).containsOnlyKeys("as:density");
    }

    @Test
    void refusesAKeyOrAValueItCannotKeepAndThenKeepsNothingOfTheRequest() {
        Map<String, String> withNull = new HashMap<>();
        withNull.put("a", "1");
        withNull.put("b", null);
        assertThatThrownBy(() -> preferences.put(ana, withNull)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> preferences.put(ana, Map.of("a b", "1"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> preferences.put(ana, Map.of("a", "x".repeat(PreferenceService.MAX_VALUE + 1))))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> preferences.put(ana, Map.of("a", "x\0"))).isInstanceOf(IllegalArgumentException.class);

        Map<String, String> many = new HashMap<>();
        for (int i = 0; i <= PreferenceService.MAX_KEYS; i++) {
            many.put("k" + i, "1");
        }
        assertThatThrownBy(() -> preferences.put(ana, many)).isInstanceOf(IllegalArgumentException.class);
        assertThat(preferences.of(ana)).isEmpty();
    }

    @Test
    void refusesARequestMeantForAnAccountThatIsNoLongerTheOneSignedIn() {
        PreferenceController controller = new PreferenceController(preferences);
        RahdarPrincipal me = new RahdarPrincipal(ben, "ben", Set.of(), false);
        assertThatThrownBy(() -> controller.change(me, new PreferencesRequest(ana, Map.of("a", "1"))))
                .isInstanceOf(ConflictException.class);
        assertThat(preferences.of(ben)).isEmpty();
        controller.change(me, new PreferencesRequest(ben, Map.of("a", "1")));
        assertThat(controller.read(me).values()).containsOnlyKeys("a");
        assertThat(preferences.of(ana)).isEmpty();
    }

    @Test
    void goesWithTheAccount() {
        preferences.put(ana, Map.of("a", "1"));
        jdbc.update("DELETE FROM app_user WHERE id = ?", ana);
        assertThat(preferences.of(ana)).isEmpty();
    }
}
