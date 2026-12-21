package io.github.sudoitir.rahdar.kernel.approval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OperationInputsTest {

    enum Speed {
        SLOW,
        FAST
    }

    record Part(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name) {}

    record Input(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED, description = "Which one.")
            UUID id,

            Speed speed,
            List<Part> parts,
            Map<String, Double> limits,
            int count) {}

    @Test
    void describesARecordAsJsonSchema() {
        assertThat(OperationInputs.schema(Input.class))
                .containsEntry("type", "object")
                .containsEntry("required", List.of("id", "count"))
                .extractingByKey("properties")
                .isEqualTo(Map.of(
                        "id", Map.of("type", "string", "format", "uuid", "description", "Which one."),
                        "speed", Map.of("type", "string", "enum", List.of("SLOW", "FAST")),
                        "parts",
                                Map.of(
                                        "type",
                                        "array",
                                        "items",
                                        Map.of(
                                                "type",
                                                "object",
                                                "properties",
                                                Map.of("name", Map.of("type", "string")),
                                                "required",
                                                List.of("name"),
                                                "additionalProperties",
                                                false)),
                        "limits", Map.of("type", "object", "additionalProperties", Map.of("type", "number")),
                        "count", Map.of("type", "integer")));
    }

    @Test
    void readsAnInput() {
        UUID id = UUID.randomUUID();
        Input input = OperationInputs.read(
                Map.of("id", id.toString(), "speed", "FAST", "limits", Map.of("rate", 1.5), "count", 2), Input.class);

        assertThat(input).isEqualTo(new Input(id, Speed.FAST, null, Map.of("rate", 1.5), 2));
    }

    @Test
    void namesTheFieldThatIsWrongAndNeverItsValue() {
        assertThatThrownBy(() -> OperationInputs.read(Map.of("count", 1), Input.class))
                .hasMessage("The input needs \"id\".");
        assertThatThrownBy(() -> OperationInputs.read(Map.of("id", "s3cret", "count", 1), Input.class))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("id")
                .hasMessageNotContaining("s3cret");
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() ->
                        OperationInputs.read(Map.of("id", id, "count", 1, "parts", List.of(Map.of())), Input.class))
                .hasMessage("The input needs \"parts.0.name\".");
        assertThatThrownBy(() -> OperationInputs.read(
                        Map.of("id", id, "count", 1, "parts", Arrays.asList((Object) null)), Input.class))
                .hasMessage("The input needs \"parts.0\".");
        for (Object count : List.of("", "2", 1.5, true)) {
            assertThatThrownBy(() -> OperationInputs.read(Map.of("id", id, "count", count), Input.class))
                    .as("count as %s", count)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("count");
        }
        assertThatThrownBy(() -> OperationInputs.read(null, Input.class)).isInstanceOf(IllegalArgumentException.class);
    }
}
