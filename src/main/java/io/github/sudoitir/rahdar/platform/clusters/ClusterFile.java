package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.platform.clusters.web.ClusterRequests.RegisterClusterRequest;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads the file that declares clusters. An entry is the body of {@code POST /clusters}, with its environment by name. A
 * value that is <code>${file:/path}</code> or <code>${env:NAME}</code> is read from there, so that the file holds no secret.
 * No message repeats a value, which may be one.
 */
@Component
@RequiredArgsConstructor
class ClusterFile {

    private static final Pattern REFERENCE = Pattern.compile("\\$\\{(file|env):([^}]+)}");
    private static final Set<String> KEYS = Set.of("name", "system", "description", "environment", "connection");
    private static final long MAX_SECRET_BYTES = 64 * 1024L;

    private final JsonMapper json;
    private final Validator validator;

    /**
     * One entry. {@code request} is null when {@code problem} says why the entry cannot be used.
     *
     * @param environment the environment's name, or null to leave the cluster where it is
     * @param digest changes with anything in the entry, a referenced secret included
     */
    record Entry(String name, String environment, RegisterClusterRequest request, String digest, String problem) {

        /** The request holds secrets. */
        @Override
        public String toString() {
            return "Entry[name=" + name + "]";
        }
    }

    /** @throws IllegalArgumentException when the file cannot be read as a list of named clusters; nothing is applied then */
    List<Entry> read(Path file) {
        Map<String, Object> root = map(load(file), "The file");
        if (!root.keySet().equals(Set.of("clusters")) || !(root.get("clusters") instanceof List<?> list)) {
            throw new IllegalArgumentException("The file must hold one list, named clusters.");
        }
        List<Entry> entries = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            Map<String, Object> entry = map(list.get(i), "clusters[" + i + "]");
            if (!(entry.get("name") instanceof String name) || name.isBlank()) {
                throw new IllegalArgumentException("clusters[" + i + "] needs a name, as text.");
            }
            if (!names.add(name)) {
                throw new IllegalArgumentException("Two clusters are named " + name + ".");
            }
            entries.add(entry(name, entry));
        }
        return entries;
    }

    private static Object load(Path file) {
        try (Reader reader = Files.newBufferedReader(file)) {
            LoaderOptions options = new LoaderOptions();
            options.setAllowDuplicateKeys(false);
            return new Yaml(new SafeConstructor(options)).load(reader);
        } catch (MarkedYAMLException e) {
            throw new IllegalArgumentException("The file is not YAML: see line "
                    + (e.getProblemMark() == null ? "?" : e.getProblemMark().getLine() + 1) + ".");
        } catch (YAMLException _) {
            throw new IllegalArgumentException("The file is not YAML.");
        } catch (IOException e) {
            throw new IllegalArgumentException(
                    "The file cannot be read: " + e.getClass().getSimpleName() + ".");
        }
    }

    private Entry entry(String name, Map<String, Object> declared) {
        try {
            for (String key : declared.keySet()) {
                if (!KEYS.contains(key)) {
                    throw new IllegalArgumentException("It has no setting " + key + ".");
                }
            }
            Map<String, Object> resolved = map(resolve(declared, "", ClusterFile::referenced), "The entry");
            String digest = digest(json.writeValueAsString(resolved));
            Map<String, Object> body = new LinkedHashMap<>(resolved);
            String environment = Objects.toString(body.remove("environment"), null);
            Map<String, Object> connection = new LinkedHashMap<>(map(body.get("connection"), "connection"));
            connection.putIfAbsent("system", body.get("system"));
            body.put("connection", connection);
            RegisterClusterRequest request = json.rebuild()
                    .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .build()
                    .convertValue(body, RegisterClusterRequest.class);
            Set<ConstraintViolation<RegisterClusterRequest>> violations = validator.validate(request);
            if (!violations.isEmpty()) {
                throw new IllegalArgumentException(violations.stream()
                        .map(v -> v.getPropertyPath() + " " + v.getMessage())
                        .sorted()
                        .collect(Collectors.joining("; ")));
            }
            return new Entry(name, environment, request, digest, null);
        } catch (JacksonException e) {
            return new Entry(name, null, null, "", "It cannot be read at " + pathOf(e) + ".");
        } catch (IllegalArgumentException e) {
            return new Entry(name, null, null, "", e.getMessage());
        }
    }

    private static String pathOf(JacksonException e) {
        String path = e.getPath().stream()
                .map(r -> r.getPropertyName() != null ? r.getPropertyName() : String.valueOf(r.getIndex()))
                .collect(Collectors.joining("."));
        return path.isEmpty() ? "connection" : path;
    }

    private static Object resolve(Object value, String at, UnaryOperator<String> read) {
        return switch (value) {
            case Map<?, ?> map -> {
                Map<String, Object> resolved = new LinkedHashMap<>();
                map.forEach((k, v) -> resolved.put(String.valueOf(k), resolve(v, at + "." + k, read)));
                yield resolved;
            }
            case List<?> list -> list.stream().map(v -> resolve(v, at, read)).toList();
            case String text -> {
                try {
                    yield read.apply(text);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException(at.substring(1) + ": " + e.getMessage());
                }
            }
            case null -> null;
            default -> {
                // YAML reads 0123 as an octal number: the password would silently be another one.
                if (at.toLowerCase(Locale.ROOT).contains("credentials")) {
                    throw new IllegalArgumentException(at.substring(1) + ": put the value in quotes.");
                }
                yield value;
            }
        };
    }

    private static String referenced(String text) {
        Matcher reference = REFERENCE.matcher(text);
        if (!reference.matches()) {
            return text;
        }
        String where = reference.group(2);
        if (reference.group(1).equals("env")) {
            String value = System.getenv(where);
            if (value == null) {
                throw new IllegalArgumentException("the environment has no variable " + where + ".");
            }
            return value;
        }
        try {
            Path path = Path.of(where);
            if (Files.size(path) > MAX_SECRET_BYTES) {
                throw new IllegalArgumentException("the file " + where + " is too large for a setting.");
            }
            return Files.readString(path, StandardCharsets.UTF_8).stripTrailing();
        } catch (IOException | InvalidPathException _) {
            throw new IllegalArgumentException("the file " + where + " cannot be read.");
        }
    }

    private static Map<String, Object> map(Object value, String what) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(what + " must be a set of settings.");
        }
        Map<String, Object> typed = new LinkedHashMap<>();
        map.forEach((k, v) -> typed.put(String.valueOf(k), v));
        return typed;
    }

    private static String digest(String text) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
