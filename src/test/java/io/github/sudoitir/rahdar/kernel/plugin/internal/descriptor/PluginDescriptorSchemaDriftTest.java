package io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The published {@code plugin.schema.json} is documentation for plugin authors; this test is the
 * drift guard that keeps it honest against the record {@link PluginDescriptorParser} actually
 * enforces, in every nested block.
 */
class PluginDescriptorSchemaDriftTest {

    /** Read only so that the validator can refuse it by name, so the schema does not offer it. */
    private static final Set<String> RETIRED = Set.of("permissions.globalOnly");

    @Test
    void schemaPropertiesMatchTheRecordComponentsAtEveryLevel() throws Exception {
        compare("", JsonMapper.builder().build().readTree(schemaText()), PluginDescriptor.class);
    }

    @Test
    void theTemplatesDescriptorIsValid() throws Exception {
        String descriptor = Files.readString(
                        Path.of("examples/plugin-template/src/main/resources/META-INF/rahdar/plugin.json"))
                .replace("${rahdar.contract}", "1")
                .replaceAll("\\$\\{[^}]+}", "2026.01.0");
        var schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(schemaText(), InputFormat.JSON);

        assertThat(schema.validate(descriptor, InputFormat.JSON)).isEmpty();
    }

    private static void compare(String path, JsonNode schema, Class<?> type) {
        Set<String> documented = new LinkedHashSet<>(schema.get("properties").propertyNames());
        Set<String> parsed = Stream.of(type.getRecordComponents())
                .map(PluginDescriptorSchemaDriftTest::jsonName)
                .filter(name -> !RETIRED.contains(path + name))
                .collect(Collectors.toSet());
        assertThat(documented)
                .as("properties of %s", path.isEmpty() ? "plugin.json" : path)
                .containsExactlyInAnyOrderElementsOf(parsed);

        for (RecordComponent component : type.getRecordComponents()) {
            JsonNode property = schema.get("properties").get(jsonName(component));
            Type item = component.getGenericType() instanceof ParameterizedType list
                    ? list.getActualTypeArguments()[0]
                    : component.getType();
            if (property != null && item instanceof Class<?> nested && nested.isRecord()) {
                compare(
                        path + component.getName() + ".",
                        property.has("items") ? property.get("items") : property,
                        nested);
            }
        }
    }

    private static String jsonName(RecordComponent component) {
        JsonProperty named = component.getAccessor().getAnnotation(JsonProperty.class);
        return named == null ? component.getName() : named.value();
    }

    private static String schemaText() throws Exception {
        return new String(
                new ClassPathResource("META-INF/rahdar/plugin.schema.json").getContentAsByteArray(),
                StandardCharsets.UTF_8);
    }
}
