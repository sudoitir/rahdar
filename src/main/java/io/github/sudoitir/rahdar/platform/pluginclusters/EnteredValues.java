package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.core.AddressSecrets;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.ClusterKind;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.Field;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor.Option;
import io.github.sudoitir.rahdar.platform.pluginclusters.InvalidClusterException.Mistake;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads what an operator entered for a cluster by the fields of its kind and of the sign-in. A field that is not shown is
 * dropped, and one that is not known is a mistake.
 *
 * <p>An edit leaves a secret it does not name as it is, unless an address now points to another server: a stored secret is
 * never sent to one it was not entered for.
 */
final class EnteredValues {

    private static final int LONGEST_LINE = 2_000;
    private static final int LONGEST_TEXT = 50_000;
    private static final Pattern HEADER_NAME = Pattern.compile("[A-Za-z0-9!#$%&'*+.^_`|~-]{1,100}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    /** @param addresses the {@code url} fields that have a value, by name */
    record Read(ClusterConfig config, Map<String, String> addresses) {}

    private final ObjectMapper mapper;
    private final List<Mistake> mistakes = new ArrayList<>();
    private final Map<String, Object> values = new HashMap<>();
    private final Map<String, String> secrets = new HashMap<>();
    private final Map<String, String> addresses = new LinkedHashMap<>();

    private EnteredValues(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * @param secrets those to set, and with null those to remove
     * @param before what is stored, or null for a new cluster
     * @throws InvalidClusterException naming every mistake
     */
    static Read read(
            ObjectMapper mapper,
            ClusterKind kind,
            String authType,
            Map<String, Object> values,
            Map<String, String> secrets,
            ClusterConfig before) {
        if (!kind.auth().contains(authType)) {
            throw new InvalidClusterException(
                    List.of(new Mistake("authType", "Choose one of " + String.join(", ", kind.auth()) + ".")));
        }
        EnteredValues entered = new EnteredValues(mapper);
        entered.readAll(
                Stream.concat(SignIn.fields(authType).stream(), kind.fields().stream())
                        .toList(),
                values,
                secrets,
                before);
        if (!entered.mistakes.isEmpty()) {
            throw new InvalidClusterException(entered.mistakes);
        }
        return new Read(ClusterConfig.of(entered.values, entered.secrets), entered.addresses);
    }

    private void readAll(
            List<Field> fields, Map<String, Object> given, Map<String, String> givenSecrets, ClusterConfig before) {
        requireKnown(fields, given.keySet(), false);
        requireKnown(fields, givenSecrets.keySet(), true);
        List<Field> shownSecrets = new ArrayList<>();
        for (Field field : fields) {
            if (!shown(field)) {
                continue;
            }
            if (field.secret()) {
                shownSecrets.add(field);
            } else {
                readValue(field, given.get(field.name()));
            }
        }
        boolean elsewhere = before != null && pointsElsewhere(before);
        shownSecrets.forEach(field -> readSecret(field, givenSecrets, before, elsewhere));
    }

    private void requireKnown(List<Field> fields, Iterable<String> names, boolean secret) {
        for (String name : names) {
            Field known = fields.stream()
                    .filter(f -> f.name().equals(name))
                    .findFirst()
                    .orElse(null);
            if (known == null) {
                mistake(name, "There is no such field.");
            } else if (known.secret() != secret) {
                mistake(name, secret ? "It is not a secret, so it goes under config." : "It goes under secrets.");
            }
        }
    }

    private boolean shown(Field field) {
        return field.showWhen() == null
                || Objects.equals(
                        values.get(field.showWhen().field()), field.showWhen().equals());
    }

    private void readValue(Field field, Object given) {
        Object value = given instanceof String text && text.isBlank() ? null : given;
        if (value == null) {
            value = field.defaultValue();
        }
        if (value == null && "boolean".equals(field.type())) {
            value = false;
        }
        if (value == null) {
            if (field.required()) {
                mistake(field.name(), "It is required.");
            }
            return;
        }
        String wrong = wrong(field, value);
        if (wrong != null) {
            mistake(field.name(), wrong);
            return;
        }
        Object kept = value instanceof String text && !"textarea".equals(field.type()) ? text.strip() : value;
        values.put(field.name(), kept);
        if ("url".equals(field.type())) {
            addresses.put(field.name(), (String) kept);
        }
    }

    /** What is wrong with the value, or null. */
    private String wrong(Field field, Object value) {
        switch (field.type()) {
            case "number" -> {
                return value instanceof Number ? null : "It has to be a number.";
            }
            case "boolean" -> {
                return value instanceof Boolean ? null : "It has to be true or false.";
            }
            default -> {
                if (!(value instanceof String text)) {
                    return "It has to be a text.";
                }
                boolean lines = "textarea".equals(field.type()) || "json".equals(field.type());
                String wrong = wrongText(text, lines);
                return wrong != null ? wrong : wrong(field, text.strip());
            }
        }
    }

    private static String wrongText(String text, boolean lines) {
        if (text.length() > (lines ? LONGEST_TEXT : LONGEST_LINE)) {
            return "It is too long.";
        }
        boolean control =
                lines ? text.indexOf('\0') >= 0 : CONTROL.matcher(text).find();
        return control ? "It has a character that cannot be used." : null;
    }

    private String wrong(Field field, String text) {
        return switch (field.type()) {
            case "url" -> wrongAddress(field.name(), text);
            case "select" ->
                field.options().stream().map(Option::value).anyMatch(text::equals)
                        ? null
                        : "Choose one of the options.";
            case "duration" -> wrongDuration(text);
            case "json" -> wrongJson(text);
            default ->
                SignIn.HEADER.equals(field.name()) && !HEADER_NAME.matcher(text).matches()
                        ? "It is not the name of a header."
                        : null;
        };
    }

    private static String wrongAddress(String name, String text) {
        if (AddressSecrets.hasAccount(text)) {
            return "Leave the user name and the password out of the address.";
        }
        URI address = parsed(text);
        if (address == null || address.getScheme() == null || address.getHost() == null) {
            return "It is not a whole address, such as https://service.example.com.";
        }
        boolean http = address.getScheme().toLowerCase(Locale.ROOT).matches("https?");
        return SignIn.TOKEN_URL.equals(name) && !http ? "It has to begin with https:// or http://." : null;
    }

    private static String wrongDuration(String text) {
        try {
            return Duration.parse(text).isNegative() ? "It cannot be less than nothing." : null;
        } catch (DateTimeParseException _) {
            return "It is not a duration, such as PT30S.";
        }
    }

    private String wrongJson(String text) {
        try {
            mapper.readTree(text);
            return null;
        } catch (JacksonException _) {
            return "It is not valid JSON.";
        }
    }

    private void readSecret(Field field, Map<String, String> given, ClusterConfig before, boolean elsewhere) {
        String name = field.name();
        String stored = before == null ? null : before.secret(name);
        String value = given.get(name);
        if (!given.containsKey(name) && stored != null) {
            if (elsewhere) {
                mistake(name, "Enter it again, because an address changed.");
            } else {
                secrets.put(name, stored);
            }
            return;
        }
        if (value == null || value.isEmpty()) {
            if (field.required()) {
                mistake(name, "It is required.");
            }
            return;
        }
        boolean lines = !SignIn.isPart(name);
        String wrong = wrongText(value, lines);
        if (wrong != null) {
            mistake(name, wrong);
        } else {
            secrets.put(name, value);
        }
    }

    private boolean pointsElsewhere(ClusterConfig before) {
        return addresses.entrySet().stream()
                .anyMatch(now -> !origin(now.getValue()).equals(origin(before.text(now.getKey()))));
    }

    /** The scheme, host and port: whom a secret is sent to, and whether it is encrypted on the way. */
    static String origin(String address) {
        URI uri = address == null ? null : parsed(address);
        if (uri == null || uri.getScheme() == null || uri.getHost() == null) {
            return "";
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        if (port < 0) {
            port = switch (scheme) {
                case "https" -> 443;
                case "http" -> 80;
                default -> -1;
            };
        }
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + ":" + port;
    }

    private static URI parsed(String address) {
        try {
            return new URI(address);
        } catch (URISyntaxException _) {
            return null;
        }
    }

    private void mistake(String field, String message) {
        mistakes.add(new Mistake(field, message));
    }
}
