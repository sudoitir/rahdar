package io.github.sudoitir.rahdar.kernel.core.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

import io.github.sudoitir.rahdar.support.PostgresIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Regenerates {@code web/openapi.json} from the live springdoc document and fails
 * if the committed snapshot is stale. This is how ADR-0019's OpenAPI generation
 * works without a running server in the build: the snapshot is a test artifact,
 * {@code npm run gen:api} turns it into {@code web/src/api/schema.d.ts}, and CI's
 * {@code git diff --exit-code} catches any undeclared contract drift.
 *
 * <p>Keys are sorted on write so the diff is stable regardless of springdoc's
 * internal ordering.
 */
class OpenApiSnapshotTest extends PostgresIntegrationTest {

    private static final Path SNAPSHOT = Path.of("web", "openapi.json");

    private final ObjectMapper mapper = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build();

    @Autowired
    WebApplicationContext webContext;

    /** ADR-0264: the interactive console is opt-in, the document it reads is not. */
    @Test
    void swaggerUiIsOffByDefaultWhileTheDocumentIsServed() throws Exception {
        MockMvc mvc = webAppContextSetup(webContext).build();

        mvc.perform(get("/v3/api-docs").accept("application/json")).andExpect(status().isOk());
        mvc.perform(get("/swagger-ui.html")).andExpect(status().isNotFound());
        mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
    }

    @Test
    void openApiSnapshotIsCurrent() throws Exception {
        MockMvc mvc = webAppContextSetup(webContext).build();

        String body = mvc.perform(get("/v3/api-docs").accept("application/json"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        // Re-serialise through a key-sorted mapper so ordering never causes a diff.
        JsonNode tree = mapper.readTree(body);
        // info.version is the running Rahdar version; the snapshot pins it so the file is stable.
        ((ObjectNode) tree.get("info")).put("version", "0.0.0");
        String pretty = mapper.writeValueAsString(tree) + "\n";

        String existing = Files.exists(SNAPSHOT) ? Files.readString(SNAPSHOT, StandardCharsets.UTF_8) : null;
        if (!pretty.equals(existing)) {
            Files.writeString(SNAPSHOT, pretty, StandardCharsets.UTF_8);
        }

        assertThat(pretty)
                .as("web/openapi.json is stale — it has been rewritten; run `npm --prefix web run gen:api`, "
                        + "review the schema.d.ts diff, and commit both")
                .isEqualTo(existing);
    }

    /** A generated client's method names come from these: each is its own, and none is numbered by chance. */
    @Test
    void everyOperationHasANameOfItsOwn() throws Exception {
        MockMvc mvc = webAppContextSetup(webContext).build();

        List<String> ids = mapper.readTree(mvc.perform(get("/v3/api-docs").accept("application/json"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8))
                .path("paths")
                .valueStream()
                .flatMap(JsonNode::valueStream)
                .map(operation -> operation.path("operationId").asString(""))
                .filter(id -> !id.isEmpty())
                .toList();

        assertThat(ids).hasSizeGreaterThan(300).doesNotHaveDuplicates().noneMatch(id -> id.matches(".*_\\d+"));
    }

    /** ADR-0149: a list is the paged envelope; no GET returns a bare array. */
    @Test
    void noGetReturnsATopLevelArray() throws Exception {
        MockMvc mvc = webAppContextSetup(webContext).build();

        JsonNode paths = mapper.readTree(mvc.perform(get("/v3/api-docs").accept("application/json"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8))
                .path("paths");

        List<String> bare = new ArrayList<>();
        paths.properties().forEach(path -> {
            if (!path.getKey().startsWith("/api/v1/")) {
                return;
            }
            path.getValue()
                    .path("get")
                    .path("responses")
                    .path("200")
                    .path("content")
                    .properties()
                    .forEach(content -> {
                        if ("array"
                                .equals(content.getValue()
                                        .path("schema")
                                        .path("type")
                                        .asString())) {
                            bare.add(path.getKey());
                        }
                    });
        });
        assertThat(bare).as("GET endpoints that return a bare array").isEmpty();
    }

    /**
     * Every list answers its rows in {@code data}, and one with a {@code next} is read on with {@code cursor} and
     * {@code size}. Installed plugins read the two exceptions, so those keep the shape they had.
     */
    @Test
    void everyListAnswersInOneShapeAndTakesTheSameParameters() throws Exception {
        MockMvc mvc = webAppContextSetup(webContext).build();
        Set<String> readByPlugins = Set.of("/api/v1/gate/operations", "/api/v1/held-operations");

        JsonNode document = mapper.readTree(mvc.perform(get("/v3/api-docs").accept("application/json"))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8));
        JsonNode schemas = document.path("components").path("schemas");

        List<String> rowsNotInData = new ArrayList<>();
        List<String> withoutCursorAndSize = new ArrayList<>();
        List<String> pagedByCursor = new ArrayList<>();
        document.path("paths").properties().forEach(path -> {
            JsonNode operation = path.getValue().path("get");
            if (!path.getKey().startsWith("/api/v1/") || readByPlugins.contains(path.getKey())) {
                return;
            }
            operation
                    .path("responses")
                    .path("200")
                    .path("content")
                    .valueStream()
                    .forEach(content -> {
                        String ref = content.path("schema").path("$ref").asString("");
                        JsonNode properties = schemas.path(ref.substring(ref.lastIndexOf('/') + 1))
                                .path("properties");
                        if (!properties.has("next")) {
                            return;
                        }
                        if (properties.has("items")
                                || !"array"
                                        .equals(properties
                                                .path("data")
                                                .path("type")
                                                .asString(""))) {
                            rowsNotInData.add(path.getKey());
                        }
                        pagedByCursor.add(path.getKey());
                        List<String> parameters = operation
                                .path("parameters")
                                .valueStream()
                                .map(parameter -> parameter.path("name").asString(""))
                                .toList();
                        if (!parameters.containsAll(List.of("cursor", "size"))) {
                            withoutCursorAndSize.add(path.getKey());
                        }
                    });
        });

        assertThat(pagedByCursor)
                .contains("/api/v1/inbox", "/api/v1/clusters/{clusterId}/audit")
                .hasSizeGreaterThan(15);
        assertThat(rowsNotInData)
                .as("GET endpoints with a next page whose rows are not in data")
                .isEmpty();
        assertThat(withoutCursorAndSize)
                .as("GET endpoints with a next page and no cursor or size")
                .isEmpty();
    }

    /** ADR-0096: Jackson 3 rejects a request missing a primitive, so the contract must require it. */
    @Test
    void primitiveRequestFieldsAreRequired() throws Exception {
        MockMvc mvc = webAppContextSetup(webContext).build();

        JsonNode schemas = mapper.readTree(mvc.perform(get("/v3/api-docs").accept("application/json"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString(StandardCharsets.UTF_8))
                .path("components")
                .path("schemas");

        assertThat(schemas.path("BulkPreviewRequest")
                        .path("required")
                        .valueStream()
                        .map(JsonNode::asString))
                .contains("operation", "disconnectConsumers");
        assertThat(schemas.path("BulkExecuteRequest")
                        .path("required")
                        .valueStream()
                        .map(JsonNode::asString))
                .contains("planHash", "override", "continueOnFailure");
    }
}
