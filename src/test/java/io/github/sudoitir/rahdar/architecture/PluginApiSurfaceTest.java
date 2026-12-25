package io.github.sudoitir.rahdar.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.sudoitir.rahdar.kernel.plugin.internal.validation.PluginApiTypes;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Member;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;

/**
 * Writes what a plugin can compile against to {@code docs/plugin-api.txt}, one line for each type and member
 * (ADR-0315). The file is committed, so a pull request shows a change of the plugin API, and
 * {@code scripts/plugin-api-compat.sh} compares it with the last release. CI's {@code git diff --exit-code} catches an
 * uncommitted change.
 */
class PluginApiSurfaceTest {

    private static final Path SNAPSHOT = Path.of("docs", "plugin-api.txt");
    private static final String ROOT = "io.github.sudoitir.rahdar";

    @Test
    void theCommittedSurfaceIsTheRealOne() throws Exception {
        Set<String> lines = new TreeSet<>();
        for (Class<?> type : apiTypes()) {
            lines.add(line(type, type.toGenericString()));
            parents(type).forEach(parent -> lines.add(line(type, "is a " + parent)));
            members(type).filter(m -> !namesInternalType(m)).forEach(m -> {
                lines.add(line(type, describe(m)));
                if (owed(m)) {
                    lines.add(line(type, "must implement " + describe(m)));
                }
            });
        }
        String text = String.join("\n", lines) + "\n";
        if (!Files.exists(SNAPSHOT) || !text.equals(Files.readString(SNAPSHOT, StandardCharsets.UTF_8))) {
            Files.writeString(SNAPSHOT, text, StandardCharsets.UTF_8);
        }
        assertThat(lines).hasSizeGreaterThan(100);
    }

    /** Annotated types and the public types nested in them. */
    private static List<Class<?>> apiTypes() {
        List<Class<?>> out = new ArrayList<>();
        for (JavaClass type : new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(ROOT)) {
            Class<?> reflected = type.reflect();
            if (PluginApiTypes.isApi(reflected) && Modifier.isPublic(reflected.getModifiers())) {
                out.add(reflected);
            }
        }
        return out;
    }

    /** One line each, so that one more parent is an addition. */
    private static Stream<String> parents(Class<?> type) {
        return Stream.concat(Stream.ofNullable(type.getGenericSuperclass()), Stream.of(type.getGenericInterfaces()))
                .map(Type::getTypeName)
                .filter(name -> !name.equals("java.lang.Object"));
    }

    /** A bean's constructor is how Rahdar builds it, not something a plugin calls. */
    private static Stream<Member> members(Class<?> type) {
        Stream<Member> constructors = AnnotatedElementUtils.hasAnnotation(type, Component.class)
                ? Stream.empty()
                : Stream.of(type.getDeclaredConstructors());
        Stream<Member> inherited = Stream.of(type.getMethods())
                .filter(m -> m.getDeclaringClass().getName().startsWith(ROOT))
                .map(Member.class::cast);
        return Stream.of(
                        constructors,
                        Stream.<Member>of(type.getDeclaredFields()),
                        Stream.<Member>of(type.getDeclaredMethods()),
                        inherited)
                .flatMap(s -> s)
                .filter(m -> !m.isSynthetic())
                .filter(m -> Modifier.isPublic(m.getModifiers()) || Modifier.isProtected(m.getModifiers()));
    }

    /**
     * A member linked to a type outside the plugin API, or that hands one out inside another, is Rahdar's own, whoever
     * can see it. One that only takes such a type inside another can be called without it.
     */
    private static boolean namesInternalType(Member member) {
        return switch (member) {
            case Field f -> handsOutInternal(f.getGenericType());
            case Method m -> handsOutInternal(m.getGenericReturnType()) || anyInternal(m);
            case Constructor<?> c -> anyInternal(c);
            default -> false;
        };
    }

    private static boolean handsOutInternal(Type type) {
        return switch (type) {
            case Class<?> c -> internal(c);
            case ParameterizedType p ->
                handsOutInternal(p.getRawType())
                        || Stream.of(p.getActualTypeArguments()).anyMatch(PluginApiSurfaceTest::handsOutInternal);
            case GenericArrayType a -> handsOutInternal(a.getGenericComponentType());
            case WildcardType w -> Stream.of(w.getUpperBounds()).anyMatch(PluginApiSurfaceTest::handsOutInternal);
            default -> false;
        };
    }

    private static boolean anyInternal(Executable executable) {
        return Stream.of(executable.getParameterTypes()).anyMatch(PluginApiSurfaceTest::internal);
    }

    private static boolean internal(Class<?> type) {
        Class<?> element = type.isArray() ? type.componentType() : type;
        return element.getName().startsWith(ROOT) && !PluginApiTypes.isApi(element);
    }

    /** With type arguments, which {@code Member.toString()} leaves out, and without the root package. */
    private static String line(Class<?> type, String text) {
        return (type.getName() + "\t" + text).replace(ROOT + ".", "");
    }

    /** What an implementation has to bring itself: an annotation's element with a default is not. */
    private static boolean owed(Member member) {
        return member instanceof Method m && Modifier.isAbstract(m.getModifiers()) && m.getDefaultValue() == null;
    }

    /**
     * Without what a caller cannot tell: whether a method has a body or takes a lock. With a constant's value, which the
     * compiler copies into the plugin.
     */
    private static String describe(Member member) {
        return switch (member) {
            case Field f -> f.toGenericString() + constant(f);
            case Executable e ->
                e.toGenericString().replaceFirst("\\b(abstract|default) ", "").replace("synchronized ", "");
            default -> throw new IllegalArgumentException(member.toString());
        };
    }

    private static String constant(Field field) {
        boolean copied = Modifier.isStatic(field.getModifiers())
                && Modifier.isFinal(field.getModifiers())
                && (field.getType().isPrimitive() || field.getType() == String.class);
        if (!copied) {
            return "";
        }
        try {
            field.setAccessible(true);
            return " = " + String.valueOf(field.get(null)).replace("\n", "\\n");
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(field.toString(), e);
        }
    }
}
