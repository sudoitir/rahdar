package io.github.sudoitir.rahdar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.sudoitir.rahdar.kernel.core.ProblemType;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Every API problem type is declared once, as a {@code public static final ProblemType} constant (ADR-0260), and
 * this test writes them to {@code docs/problems.json}, which the documentation site renders as the page at each
 * type's URI. Same pattern as {@code ManifestSnapshotTest}: the file is regenerated here, and CI's
 * {@code git diff --exit-code} catches an uncommitted change.
 */
class ProblemCatalogueTest {

    private static final Path SNAPSHOT = Path.of("docs", "problems.json");
    private static final String ROOT = "io.github.sudoitir.rahdar";

    private record Declared(String module, ProblemType type) {}

    @Test
    void everyDeclaredTypeIsDocumentedAndNoneIsLost() throws Exception {
        List<Declared> declared = declaredTypes();

        Set<String> seen = new TreeSet<>();
        for (Declared d : declared) {
            assertThat(seen.add(d.type().slug()))
                    .as("slug %s is declared twice", d.type().slug())
                    .isTrue();
        }

        // A migration or a refactor may rename a constant, never a slug: clients switch on it.
        assertThat(seen).containsAll(slugsBeforeTheRegistry());

        List<Map<String, Object>> types = declared.stream()
                .sorted(Comparator.comparing(d -> d.type().slug()))
                .map(ProblemCatalogueTest::entry)
                .toList();
        String pretty = JsonMapper.builder()
                        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                        .enable(SerializationFeature.INDENT_OUTPUT)
                        .build()
                        .writeValueAsString(Map.of("schema", 1, "types", types))
                + "\n";
        String existing = Files.exists(SNAPSHOT) ? Files.readString(SNAPSHOT, StandardCharsets.UTF_8) : null;
        if (!pretty.equals(existing)) {
            Files.writeString(SNAPSHOT, pretty, StandardCharsets.UTF_8);
        }
        assertThat(Files.readString(SNAPSHOT, StandardCharsets.UTF_8)).isEqualTo(pretty);
    }

    @Test
    void everyDescriptionSaysWhatToDoInPlainPunctuation() {
        for (Declared d : declaredTypes()) {
            String text = d.type().title() + " " + d.type().description();
            assertThat(text)
                    .as("%s uses plain punctuation (no em dash, en dash or middle dot)", d.type())
                    .doesNotContain("\u2014", "\u2013", "\u00b7");
            assertThat(d.type().description().length())
                    .as("%s has a description of a sentence or more", d.type())
                    .isGreaterThan(30);
        }
    }

    private static Map<String, Object> entry(Declared d) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("slug", d.type().slug());
        entry.put("title", d.type().title());
        entry.put(
                "statuses",
                d.type().statuses().stream().map(s -> s.value()).sorted().toList());
        entry.put("description", d.type().description());
        entry.put("module", d.module());
        return entry;
    }

    private static List<Declared> declaredTypes() {
        var classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT);
        List<Declared> out = new ArrayList<>();
        for (JavaClass type : classes) {
            for (JavaField field : type.getFields()) {
                var reflected = field.reflect();
                if (reflected.getType() == ProblemType.class
                        && Modifier.isStatic(reflected.getModifiers())
                        && Modifier.isPublic(reflected.getModifiers())) {
                    try {
                        reflected.setAccessible(true);
                        out.add(new Declared(moduleOf(type.getPackageName()), (ProblemType) reflected.get(null)));
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(field.getFullName(), e);
                    }
                }
            }
        }
        return out;
    }

    /** {@code feature.sql.web} is module {@code feature.sql}. */
    private static String moduleOf(String packageName) {
        String[] parts = packageName.substring(ROOT.length() + 1).split("\\.");
        return parts.length == 1 ? parts[0] : parts[0] + "." + parts[1];
    }

    private static Set<String> slugsBeforeTheRegistry() {
        try (InputStream in = ProblemCatalogueTest.class.getResourceAsStream("/problems/pre-registry-slugs.txt")) {
            assertThat(in).isNotNull();
            return new TreeSet<>(new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .lines()
                    .filter(l -> !l.isBlank())
                    .toList());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
