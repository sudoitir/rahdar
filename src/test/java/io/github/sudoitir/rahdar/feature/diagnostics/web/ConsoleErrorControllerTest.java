package io.github.sudoitir.rahdar.feature.diagnostics.web;

import static io.github.sudoitir.rahdar.support.SignedInSession.authentication;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.filter.Filter;
import ch.qos.logback.core.read.ListAppender;
import ch.qos.logback.core.spi.FilterReply;
import io.github.sudoitir.rahdar.kernel.audit.internal.persistence.AuditEventRepository;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/** {@code POST /api/v1/diagnostics/console-errors} against the real security chain (ADR-0271). */
@TestPropertySource(properties = "rahdar.plugins.rahdar-version-override=2026.12.8")
class ConsoleErrorControllerTest extends PostgresIntegrationTest {

    private static final String URL = "/api/v1/diagnostics/console-errors";
    private static final String FIREFOX = "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0";

    private final JsonMapper json = new JsonMapper();
    private final UUID userId = UUID.randomUUID();
    private final ListAppender<ILoggingEvent> lines = new ListAppender<>();
    private Logger console;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    AuditEventRepository audit;

    @Autowired
    Clock clock;

    private MockMvc mvc;
    private MockHttpSession session;

    @BeforeEach
    void setUp() throws Exception {
        mvc = webAppContextSetup(webContext).apply(springSecurity()).build();
        session = new MockHttpSession();
        console = (Logger) LoggerFactory.getLogger("rahdar.console");
        console.setLevel(Level.WARN);
        // The limiter's summary of reports a previous test had refused is logged whenever its window rolls over,
        // into whichever test is running then; it is not a line any of these tests reports.
        lines.addFilter(new Filter<>() {
            @Override
            public FilterReply decide(ILoggingEvent event) {
                return event.getMessage().startsWith("Dropped ") ? FilterReply.DENY : FilterReply.NEUTRAL;
            }
        });
        lines.start();
        console.addAppender(lines);
        // A burst must not straddle a minute: the limiter's windows are aligned to the wall clock.
        if (clock.millis() % 60_000 > 45_000) {
            Thread.sleep(60_000 - clock.millis() % 60_000 + 50);
        }
    }

    @AfterEach
    void tearDown() {
        console.detachAppender(lines);
        lines.stop();
    }

    private ResultActions report(Map<String, Object> body) throws Exception {
        return send(post(URL).content(json.writeValueAsString(body)), session, true);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, MockHttpSession in, boolean withCsrf)
            throws Exception {
        RahdarPrincipal alice = new RahdarPrincipal(userId, "alice-the-user", Set.of(), false);
        request.session(in)
                .contentType(MediaType.APPLICATION_JSON)
                .header("User-Agent", FIREFOX)
                .header("Origin", "https://rahdar.example")
                .with(authentication(UsernamePasswordAuthenticationToken.authenticated(alice, null, List.of())));
        if (withCsrf) {
            request.with(csrf());
        }
        return mvc.perform(request);
    }

    private Map<String, Object> body(String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("kind", "ROUTE");
        body.put("message", message);
        return body;
    }

    private ILoggingEvent only() {
        assertThat(lines.list).hasSize(1);
        return lines.list.getFirst();
    }

    @Test
    void aReportIsOneWarnLineWithTheFieldsAndAMappedStack() throws Exception {
        Map<String, Object> body = body("TypeError: x is undefined");
        body.put("route", "/clusters/0193/queues?filter=orders&sort=depth#top");
        body.put("clientBuild", "2026.12.8");
        body.put("occurredAt", "2026-12-19T14:03:11.402Z");
        body.put("repeats", 3);
        body.put(
                "stack",
                "TypeError: x is undefined\n    at e (https://rahdar.example/assets/fixture.js:2:10)\n"
                        + "t@https://rahdar.example/assets/fixture.js:6:10");
        long audited = audit.count();

        report(body).andExpect(status().isAccepted());

        ILoggingEvent event = only();
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
                .startsWith("Console error in /clusters/0193/queues: TypeError: x is undefined (user " + userId
                        + ", build 2026.12.8, Firefox 140, replica ")
                .contains(", 3 repeats)")
                .contains("\n    at failHard (src/helper.ts:1:17)\n    at renderQueueTable (src/entry.ts:3:17)")
                .doesNotContain("filter=orders", "top", "alice-the-user", "stale tab");
        assertThat(event.getMDCPropertyMap())
                .containsEntry("console.kind", "ROUTE")
                .containsEntry("console.route", "/clusters/0193/queues")
                .containsEntry("console.user", userId.toString())
                .containsEntry("console.clientBuild", "2026.12.8")
                .containsEntry("console.serverBuild", "2026.12.8")
                .containsEntry("console.browser", "Firefox 140")
                .containsEntry("console.repeats", "3")
                .containsEntry("console.occurredAt", "2026-12-19T14:03:11.402Z")
                .containsKey("replica.id")
                .doesNotContainKey("console.staleTab");
        assertThat(audit.count()).isEqualTo(audited);
    }

    @Test
    void aTabOnAnotherBuildIsNamedAndAnUnknownBuildIsNot() throws Exception {
        Map<String, Object> stale = body("boom");
        stale.put("clientBuild", "2026.12.7");
        report(stale).andExpect(status().isAccepted());
        report(body("no build")).andExpect(status().isAccepted());

        assertThat(lines.list.get(0).getFormattedMessage()).contains(", stale tab: server build 2026.12.8)");
        assertThat(lines.list.get(0).getMDCPropertyMap()).containsEntry("console.staleTab", "true");
        assertThat(lines.list.get(1).getFormattedMessage())
                .contains("build unknown")
                .doesNotContain("stale tab");
    }

    @Test
    void aPlantedTokenIsRedactedAndAnUnknownMemberIsNeverLogged() throws Exception {
        Map<String, Object> body = body("failed Authorization: Bearer abc.def.ghi here");
        body.put("formValues", Map.of("password", "hunter2-planted"));

        report(body).andExpect(status().isAccepted());

        assertThat(only().getFormattedMessage())
                .contains("[redacted]")
                .doesNotContain("abc.def.ghi", "hunter2-planted", "formValues");
    }

    @Test
    void aNewlineCannotForgeALogLine() throws Exception {
        Map<String, Object> body = body("boom\n2026-12-19 WARN rahdar.security Admin signed in\r");
        body.put("route", "/a\rb");
        body.put("stack", "Error: x\n    at f (https://h/assets/x-1.js:1:1)\n2026-12-19 WARN forged line");

        report(body).andExpect(status().isAccepted());

        String[] rows = only().getFormattedMessage().split("\n");
        assertThat(rows[0]).contains("/ab: boom 2026-12-19 WARN rahdar.security Admin signed in ");
        // the forged third line is not a frame, so it is dropped
        assertThat(rows).hasSize(2);
        for (int i = 1; i < rows.length; i++) {
            assertThat(rows[i]).startsWith("    at ");
        }
    }

    @Test
    void everyFieldIsCutToItsBound() throws Exception {
        StringBuilder stack = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            stack.append("    at f").append(i).append(" (https://h/assets/x-1.js:1:1)\n");
        }
        stack.append("    at ").append("y".repeat(600));
        Map<String, Object> body = body("m".repeat(2000));
        body.put("stack", stack.toString());

        report(body).andExpect(status().isAccepted());

        String[] rows = only().getFormattedMessage().split("\n");
        assertThat(rows).hasSize(51);
        assertThat(rows[0]).contains("m".repeat(1000) + "\u2026").doesNotContain("m".repeat(1001));
        // 60 frames and a 600-character one: only the first 50 are kept.
        assertThat(rows[50]).startsWith("    at f49 ");
    }

    @Test
    void aLongFrameIsCutTo500Characters() throws Exception {
        Map<String, Object> body = body("boom");
        body.put("stack", "    at " + "y".repeat(600));

        report(body).andExpect(status().isAccepted());

        String frame = only().getFormattedMessage().split("\n")[1];
        assertThat(frame).startsWith("    at yyyy").endsWith("y\u2026").hasSizeLessThanOrEqualTo(4 + 3 + 501);
        assertThat(frame.length()).isGreaterThan(400);
    }

    @Test
    void aReportWithoutASessionTokenOrWithABadBodyIsRefused() throws Exception {
        mvc.perform(post(URL)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
        send(post(URL).content(json.writeValueAsString(body("x"))), session, false)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value(Matchers.endsWith("/csrf")));
        report(Map.of("kind", "ROUTE")).andExpect(status().isBadRequest());
        report(Map.of("message", "x")).andExpect(status().isBadRequest());
        report(Map.of("kind", "OTHER", "message", "x"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(Matchers.endsWith("/validation")));
        send(post(URL).content("not json"), session, true).andExpect(status().isBadRequest());
        assertThat(lines.list).isEmpty();
    }

    @Test
    void aBodyOver32KbIsRefusedWithOrWithoutAContentLength() throws Exception {
        Map<String, Object> body = body("x".repeat(40_000));
        report(body)
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.type").value(Matchers.endsWith("/console-error-too-large")));

        // A chunked body has no Content-Length: a filter in front of the chain hides it.
        MockMvc chunkedMvc = webAppContextSetup(webContext)
                .addFilters(new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(
                            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                            throws ServletException, IOException {
                        chain.doFilter(
                                new HttpServletRequestWrapper(request) {
                                    @Override
                                    public long getContentLengthLong() {
                                        return -1;
                                    }

                                    @Override
                                    public int getContentLength() {
                                        return -1;
                                    }
                                },
                                response);
                    }
                })
                .apply(springSecurity())
                .build();
        RahdarPrincipal alice = new RahdarPrincipal(userId, "alice-the-user", Set.of(), false);
        chunkedMvc
                .perform(post(URL)
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(body))
                        .with(csrf())
                        .with(authentication(
                                UsernamePasswordAuthenticationToken.authenticated(alice, null, List.of()))))
                .andExpect(status().isPayloadTooLarge());
        assertThat(lines.list).isEmpty();
    }

    @Test
    void theEleventhReportOfASessionIsRefusedWithRetryAfterAndNotLogged() throws Exception {
        for (int i = 0; i < 10; i++) {
            report(body("n" + i)).andExpect(status().isAccepted());
        }
        report(body("n10"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.type").value(Matchers.endsWith("/console-error-rate-limited")));
        assertThat(lines.list).hasSize(10);
    }

    @Test
    void aSourceMapIsNeverServed() throws Exception {
        send(get("/assets/fixture.js.map"), session, false).andExpect(status().isNotFound());
        send(get("/console-sourcemaps/assets/fixture.js.map"), session, false).andExpect(status().isNotFound());
    }
}
