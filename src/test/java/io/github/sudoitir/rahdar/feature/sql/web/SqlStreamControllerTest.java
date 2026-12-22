package io.github.sudoitir.rahdar.feature.sql.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import com.jayway.jsonpath.JsonPath;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterEntity;
import io.github.sudoitir.rahdar.platform.clusters.internal.persistence.ClusterRepository;
import io.github.sudoitir.rahdar.support.AdminAuthenticationExtension;
import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import io.github.sudoitir.rahdar.system.artemis.ArtemisModule;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.WebApplicationContext;

/**
 * {@code GET /api/v1/sql/stream?ticket=…}: the search's stream, opened by the reference {@code /sql/query} hands back
 * (ADR-0064). A refusal that happens after the stream is open (a reused reference, a broker that will not answer) has
 * to arrive as an {@code error} frame on a 200 stream, because an {@code EventSource} cannot read the body of a
 * non-200 and "connection failed" with no reason is not actionable.
 */
@ExtendWith(AdminAuthenticationExtension.class)
class SqlStreamControllerTest extends PostgresIntegrationTest {

    MockMvc mvc;

    @Autowired
    WebApplicationContext webContext;

    @Autowired
    ClusterRepository clusters;

    private UUID clusterId;
    /** A search of this test's own cluster: another class may have left one that does not answer. */
    private String nothingHere;

    @BeforeEach
    void setUp() {
        mvc = webAppContextSetup(webContext).build();
        String name = "c-" + UUID.randomUUID();
        clusterId = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, name, null, null))
                .getId();
        nothingHere = "SELECT * FROM \"NOTHING.HERE\" WHERE cluster = '" + name + "'";
    }

    @AfterEach
    void cleanUp() {
        clusters.deleteById(clusterId);
    }

    /** Post the search and return the reference the stream is opened with. */
    private String ticket(String query) throws Exception {
        String body = mvc.perform(post("/api/v1/sql/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":" + quote(query) + ",\"mode\":\"RUN\"}"))
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return JsonPath.read(body, "$.ticket");
    }

    private static String quote(String s) {
        return '"' + s.replace("\\", "\\\\").replace("\"", "\\\"") + '"';
    }

    private String streamOf(String ticket) throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/sql/stream").param("ticket", ticket))
                .andExpect(status().isOk())
                .andReturn();
        result.getAsyncResult(5_000);
        return result.getResponse().getContentAsString();
    }

    @Test
    void aSearchOverNoQueueStillCompletesWithAClusterFrameAndADoneFrame() throws Exception {
        // No snapshot: the target list is empty. That is an answer, an empty target list and not an empty queue, and
        // it arrives as a normal completion so the console can render the difference.
        String body = streamOf(ticket(nothingHere));

        assertThat(body).contains("event:cluster").contains("event:done").doesNotContain("event:error");
        assertThat(body).contains("\"status\":\"COMPLETE\"");
    }

    @Test
    void aReferenceIsSingleUseAndSaysSoOnTheStream() throws Exception {
        String ticket = ticket(nothingHere);
        assertThat(streamOf(ticket)).contains("event:done");

        // The second attempt is a refusal the stream has to carry itself, because by then the client is an
        // EventSource and cannot read a status code's body.
        assertThat(streamOf(ticket)).contains("event:error").contains("single use");
    }

    @Test
    void aReferenceThatIsNotOneIsARefusalFrameToo() throws Exception {
        assertThat(streamOf("not-a-reference")).contains("event:error");
    }

    @Test
    void theStreamIsAnEventStreamThatProxiesDoNotBuffer() throws Exception {
        MvcResult result = mvc.perform(get("/api/v1/sql/stream").param("ticket", ticket(nothingHere)))
                .andExpect(status().isOk())
                .andReturn();
        result.getAsyncResult(5_000);

        assertThat(result.getResponse().getContentType()).startsWith("text/event-stream");
        assertThat(result.getResponse().getHeader("X-Accel-Buffering")).isEqualTo("no");
    }

    @Test
    void anEmptySearchIsRefusedRatherThanTreatedAsSelectEverything() throws Exception {
        mvc.perform(post("/api/v1/sql/query")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"\",\"mode\":\"RUN\"}"))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void aTailOverSeveralLiveClustersIsRefusedWithTheEditThatFits() throws Exception {
        UUID second = clusters.save(new ClusterEntity(ArtemisModule.SYSTEM, "c2-" + UUID.randomUUID(), null, null))
                .getId();
        try {
            mvc.perform(post("/api/v1/sql/query")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"query\":\"SELECT * FROM \\\"ORDER.IN\\\"\",\"mode\":\"TAIL\"}"))
                    .andExpect(status().isUnprocessableEntity())
                    .andReturn();
        } finally {
            clusters.deleteById(second);
        }
    }
}
