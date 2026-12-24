package io.github.sudoitir.rahdar.feature.boards;

import static io.github.sudoitir.rahdar.support.SignedInSession.authentication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

/** Boards through the API: what one keeps, who opens it, who changes it. */
class BoardControllerTest extends PostgresIntegrationTest {

    private static final String BOARDS = "/api/v1/boards";
    private static final String CHART = """
            {"id": "p1", "kind": "CHART", "title": "Backlog", "width": 2, "metric": "openbroker.backlog",
             "clusters": [], "name": "eu.*", "splitBy": "SUBSCRIPTION", "top": 5, "compare": true,
             "warnAt": 100, "criticalAt": 1000.5}
            """;
    private static final String ALERTS = """
            {"id": "p2", "kind": "ALERTS", "width": 2}
            """;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JsonMapper json;

    private MockMvc mvc;
    private UUID owner;
    private UUID mate;
    private UUID stranger;
    private UUID team;

    @BeforeEach
    void people() {
        mvc = webAppContextSetup(webContext).apply(springSecurity()).build();
        owner = user();
        mate = user();
        stranger = user();
        team = jdbc.queryForObject(
                "INSERT INTO team (name) VALUES (?) RETURNING id", UUID.class, "boards-" + UUID.randomUUID());
        for (UUID member : List.of(owner, mate)) {
            jdbc.update("""
                    INSERT INTO team_member (principal_type, team_id, user_id, role_id)
                    VALUES ('USER', ?, ?, (SELECT id FROM role WHERE name = 'TEAM_VIEWER'))
                    """, team, member);
        }
    }

    @AfterEach
    void removePeople() {
        jdbc.update("DELETE FROM app_user WHERE id IN (?, ?, ?)", owner, mate, stranger);
        jdbc.update("DELETE FROM team WHERE id = ?", team);
    }

    private UUID user() {
        return jdbc.queryForObject(
                "INSERT INTO app_user (username) VALUES (?) RETURNING id", UUID.class, "board-" + UUID.randomUUID());
    }

    private ResultActions as(UUID user, MockHttpServletRequestBuilder request) throws Exception {
        RahdarPrincipal principal = RahdarPrincipal.live(user, "someone", false);
        return mvc.perform(request.with(csrf())
                .with(authentication(UsernamePasswordAuthenticationToken.authenticated(
                        principal, null, principal.getAuthorities()))));
    }

    private static String body(String name, String sharing, String... panels) {
        return "{\"name\": \"%s\", \"range\": \"24h\", \"panels\": [%s]%s}"
                .formatted(name, String.join(",", panels), sharing);
    }

    private static MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private UUID created(String name, String sharing) throws Exception {
        String answer = as(owner, with(post(BOARDS), body(name, sharing, CHART, ALERTS)))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(json.readTree(answer).get("id").asString());
    }

    @Test
    void keepsItsPanelsInOrderAsTheyWereAskedFor() throws Exception {
        UUID id = created("Orders", "");

        as(owner, get(BOARDS + "/" + id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Orders"))
                .andExpect(jsonPath("$.range").value("24h"))
                .andExpect(jsonPath("$.audience").value("PRIVATE"))
                .andExpect(jsonPath("$.mine").value(true))
                .andExpect(jsonPath("$.panels[0].name").value("eu.*"))
                .andExpect(jsonPath("$.panels[0].criticalAt").value(1000.5))
                .andExpect(jsonPath("$.panels[0].splitBy").value("SUBSCRIPTION"))
                .andExpect(jsonPath("$.panels[1].kind").value("ALERTS"));

        as(owner, with(put(BOARDS + "/" + id), body("Orders in Europe", "", ALERTS, CHART)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Orders in Europe"))
                .andExpect(jsonPath("$.panels[0].id").value("p2"));
        as(owner, delete(BOARDS + "/" + id)).andExpect(status().isNoContent());
        as(owner, get(BOARDS + "/" + id)).andExpect(status().isNotFound());
        assertThat(jdbc.queryForList(
                        "SELECT action FROM audit_event WHERE target_type = 'board' AND target_name LIKE 'Orders%'",
                        String.class))
                .contains("board.create", "board.update", "board.delete");
    }

    @Test
    void isOpenedByWhomItIsSharedWithAndChangedByItsOwnerOnly() throws Exception {
        UUID mine = created("Mine", "");
        UUID ours = created("Ours", ", \"audience\": \"TEAM\", \"teamId\": \"" + team + "\"");
        UUID all = created("All", ", \"audience\": \"EVERYONE\"");
        String change = body("Taken", "", ALERTS);

        as(mate, get(BOARDS))
                .andExpect(jsonPath("$.data[?(@.name == 'Mine')]").isEmpty())
                .andExpect(jsonPath("$.data[?(@.name == 'Ours')].mine").value(false));
        as(mate, get(BOARDS + "/" + ours)).andExpect(status().isOk());
        as(mate, with(put(BOARDS + "/" + ours), change)).andExpect(status().isForbidden());
        as(mate, delete(BOARDS + "/" + mine)).andExpect(status().isNotFound());
        as(stranger, get(BOARDS + "/" + mine)).andExpect(status().isNotFound());
        as(stranger, get(BOARDS + "/" + ours)).andExpect(status().isNotFound());
        as(stranger, delete(BOARDS + "/" + ours)).andExpect(status().isNotFound());
        as(stranger, get(BOARDS + "/" + all)).andExpect(status().isOk());
        as(stranger, delete(BOARDS + "/" + all)).andExpect(status().isForbidden());
    }

    @Test
    void refusesASecondOfItsNameAndWhatItCannotDraw() throws Exception {
        created("One", "");
        as(owner, with(post(BOARDS), body("ONE", "", ALERTS)))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("board-name-taken")));

        String many = IntStream.rangeClosed(0, BoardService.MAX_PANELS)
                .mapToObj(i -> "{\"id\": \"p" + i + "\", \"kind\": \"ALERTS\", \"width\": 1}")
                .collect(Collectors.joining(","));
        String clusters = IntStream.range(0, 200)
                .mapToObj(_ -> "\"" + UUID.randomUUID() + "\"")
                .collect(Collectors.joining(","));
        String huge = IntStream.range(0, 5)
                .mapToObj(i -> CHART.replace("\"p1\"", "\"h" + i + "\"").replace("[]", "[" + clusters + "]"))
                .collect(Collectors.joining(","));
        for (String panels : List.of(
                many,
                ALERTS + "," + ALERTS,
                "null",
                CHART.replace("SUBSCRIPTION", "TOTAL").replace("CHART", "TOP"),
                CHART.replace("\"SUBSCRIPTION\"", "null"),
                "{\"id\": \"p\", \"kind\": \"UNKNOWN\", \"width\": 1}",
                "{\"id\": \"p\", \"kind\": \"HEATMAP\", \"width\": 1}",
                huge,
                "{\"id\": \"p\", \"kind\": \"CHART\", \"width\": 1}",
                "{\"id\": \"p\", \"kind\": \"ALERTS\", \"width\": 5}",
                "{\"id\": \"a b\", \"kind\": \"ALERTS\", \"width\": 1}",
                "{\"id\": \"p\", \"kind\": \"ALERTS\", \"width\": 1, \"top\": 21}",
                "{\"id\": \"p\", \"kind\": \"ALERTS\", \"width\": 1, \"title\": \"" + "x".repeat(201) + "\"}")) {
            as(owner, with(post(BOARDS), body("Two", "", panels))).andExpect(status().isBadRequest());
        }
        as(owner, with(post(BOARDS), "{\"name\": \"Two\", \"range\": \"soon\", \"panels\": []}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void isNotWrittenOverByAChangeToAnOlderOne() throws Exception {
        UUID id = created("Shared", ", \"audience\": \"EVERYONE\"");
        String read = updatedAt(id);
        String change = ", \"updatedAt\": \"%s\"";

        as(owner, with(put(BOARDS + "/" + id), body("Shared", change.formatted(read), ALERTS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.audience").value("PRIVATE"));
        as(
                        owner,
                        with(
                                put(BOARDS + "/" + id),
                                body("Shared", ", \"audience\": \"EVERYONE\"" + change.formatted(read), CHART)))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("board-changed")));
        as(owner, get(BOARDS + "/" + id))
                .andExpect(jsonPath("$.audience").value("PRIVATE"))
                .andExpect(jsonPath("$.panels[0].kind").value("ALERTS"));
        as(owner, with(put(BOARDS + "/" + id), body("Shared", change.formatted(updatedAt(id)), CHART)))
                .andExpect(status().isOk());
    }

    private String updatedAt(UUID id) throws Exception {
        String answer =
                as(owner, get(BOARDS + "/" + id)).andReturn().getResponse().getContentAsString();
        return json.readTree(answer).get("updatedAt").asString();
    }

    /** During a rolling upgrade the release before reads what the new one stored. */
    @Test
    void aPanelOfANewerReleaseIsPassedOverAndNotLost() throws Exception {
        UUID id = created("Newer", "");
        jdbc.update(
                "UPDATE board SET panels = '[{\"id\": \"n\", \"kind\": \"HEATMAP\", \"width\": 2, \"splitBy\": \"NODE\", \"cells\": 3}]' WHERE id = ?",
                id);

        as(owner, get(BOARDS)).andExpect(status().isOk());
        String panel = "{\"id\": \"n\", \"kind\": \"UNKNOWN\", \"width\": 2}";
        as(owner, get(BOARDS + "/" + id)).andExpect(jsonPath("$.panels[0].kind").value("UNKNOWN"));
        as(owner, with(put(BOARDS + "/" + id), body("Newer", "", panel))).andExpect(status().isBadRequest());
    }

    @Test
    void theListIsPaged() throws Exception {
        created("First", "");
        created("Second", "");

        as(owner, get(BOARDS).param("size", "1"))
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].name").value("First"))
                .andExpect(jsonPath("$.hasNext").value(true));
        as(owner, get(BOARDS).param("size", "1").param("page", "2"))
                .andExpect(jsonPath("$.data[0].name").value("Second"));
    }

    @Test
    void keepsAtMostSoMany() throws Exception {
        jdbc.update(
                "INSERT INTO board (name, time_range, owner_id) SELECT 'b' || i, '1h', ? FROM generate_series(1, ?) i",
                owner,
                BoardService.MAX_PER_USER);
        as(owner, with(post(BOARDS), body("Next", "", ALERTS)))
                .andExpect(status().isConflict())
                .andExpect(content().string(containsString("board-limit")));
    }
}
