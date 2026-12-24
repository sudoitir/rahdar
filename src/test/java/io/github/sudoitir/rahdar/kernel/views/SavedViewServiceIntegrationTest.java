package io.github.sudoitir.rahdar.kernel.views;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.SessionRequiredException;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Audience;
import io.github.sudoitir.rahdar.kernel.views.SavedView.Draft;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** Saved views against a real Postgres: who sees one, who changes one, and what a deleted team leaves. */
class SavedViewServiceIntegrationTest extends PostgresIntegrationTest {

    private static final String PAGE = "cluster/subscriptions";
    private static final Map<String, Object> SEARCH = Map.of("q", "DLQ", "sort", "-depth");

    @Autowired
    SavedViewService views;

    @Autowired
    JdbcTemplate jdbc;

    private UUID owner;
    private UUID mate;
    private UUID stranger;
    private UUID team;

    @BeforeEach
    void people() {
        owner = user();
        mate = user();
        stranger = user();
        team = jdbc.queryForObject(
                "INSERT INTO team (name) VALUES (?) RETURNING id", UUID.class, "views-" + UUID.randomUUID());
        join(owner);
        join(mate);
    }

    @AfterEach
    void removePeople() {
        SecurityContextHolder.clearContext();
        jdbc.update("DELETE FROM app_user WHERE id IN (?, ?, ?)", owner, mate, stranger);
        jdbc.update("DELETE FROM team WHERE id = ?", team);
    }

    private UUID user() {
        return jdbc.queryForObject(
                "INSERT INTO app_user (username) VALUES (?) RETURNING id", UUID.class, "view-" + UUID.randomUUID());
    }

    private void join(UUID user) {
        jdbc.update("""
                INSERT INTO team_member (principal_type, team_id, user_id, role_id)
                VALUES ('USER', ?, ?, (SELECT id FROM role WHERE name = 'TEAM_VIEWER'))
                """, team, user);
    }

    private static void as(UUID user) {
        RahdarPrincipal principal = RahdarPrincipal.live(user, "someone", false);
        SecurityContextHolder.getContext()
                .setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
    }

    private static Draft draft(String name, Audience audience, UUID teamId) {
        return new Draft(
                name, PAGE, SEARCH, Map.of("subscriptions", Map.of("hidden", List.of("consumers"))), audience, teamId);
    }

    private List<String> seenBy(UUID user) {
        as(user);
        return views.list().stream()
                .map(SavedView::name)
                .filter(name -> name.startsWith("v-"))
                .toList();
    }

    @Test
    void isSeenByItsOwnerItsTeamOrEveryone() {
        as(owner);
        SavedView mine = views.create(draft("v-mine", null, null));
        views.create(draft("v-team", Audience.TEAM, team));
        views.create(draft("v-all", Audience.EVERYONE, null));
        assertThat(mine.search()).isEqualTo(SEARCH);
        assertThat(mine.tables()).containsKey("subscriptions");
        assertThat(mine.audience()).isEqualTo(Audience.PRIVATE);

        assertThat(seenBy(owner)).containsExactly("v-all", "v-mine", "v-team");
        assertThat(seenBy(mate)).containsExactly("v-all", "v-team");
        assertThat(seenBy(stranger)).containsExactly("v-all");
    }

    @Test
    void isChangedByItsOwnerOnlyAndAPrivateOneIsNotEvenConfirmed() {
        as(owner);
        UUID mine = views.create(draft("v-mine", null, null)).id();
        UUID shared = views.create(draft("v-team", Audience.TEAM, team)).id();

        as(mate);
        Draft taken = draft("v-taken", null, null);
        assertThatThrownBy(() -> views.update(shared, taken)).isInstanceOf(ResourceForbiddenException.class);
        assertThatThrownBy(() -> views.delete(mine)).isInstanceOf(NotFoundException.class);
        as(stranger);
        assertThatThrownBy(() -> views.delete(shared)).isInstanceOf(NotFoundException.class);

        as(owner);
        assertThat(views.update(shared, draft("v-now-mine", null, null)).team()).isNull();
        views.delete(mine);
        assertThat(seenBy(owner)).containsExactly("v-now-mine");
        assertThat(seenBy(mate)).isEmpty();
    }

    @Test
    void isNotReachedByAKeyOfItsOwner() {
        RahdarPrincipal key = new RahdarPrincipal(owner, "someone", Set.of(), false, "ci");
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(key, null, key.getAuthorities()));
        assertThatThrownBy(() -> views.list()).isInstanceOf(SessionRequiredException.class);
    }

    @Test
    void isSharedOnlyWithATeamTheOwnerIsIn() {
        as(stranger);
        Draft shared = draft("v-x", Audience.TEAM, team);
        assertThatThrownBy(() -> views.create(shared)).isInstanceOf(IllegalArgumentException.class);
        Draft noTeam = draft("v-x", Audience.TEAM, null);
        assertThatThrownBy(() -> views.create(noTeam)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesASecondOfItsNameOnThePageAndWhatItCannotKeep() {
        as(owner);
        views.create(draft("v-one", null, null));
        Draft again = draft("V-ONE", null, null);
        assertThatThrownBy(() -> views.create(again)).isInstanceOf(ConflictException.class);

        Draft nul = new Draft("v-nul", PAGE, Map.of("q", "a\0b"), null, null, null);
        assertThatThrownBy(() -> views.create(nul)).isInstanceOf(IllegalArgumentException.class);
        Draft elsewhere = new Draft("v-url", "https://example.test", null, null, null, null);
        assertThatThrownBy(() -> views.create(elsewhere)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ofADeletedTeamGoesBackToItsOwner() {
        as(owner);
        views.create(draft("v-team", Audience.TEAM, team));
        jdbc.update("DELETE FROM team WHERE id = ?", team);
        assertThat(seenBy(mate)).isEmpty();
        as(owner);
        assertThat(views.list().getFirst().audience()).isEqualTo(Audience.PRIVATE);
    }
}
