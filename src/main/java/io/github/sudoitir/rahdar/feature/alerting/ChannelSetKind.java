package io.github.sudoitir.rahdar.feature.alerting;

import io.github.sudoitir.rahdar.feature.alerting.ChannelSetKind.ChannelEntry;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelEntity;
import io.github.sudoitir.rahdar.feature.alerting.internal.persistence.NotificationChannelRepository;
import io.github.sudoitir.rahdar.feature.sets.Declared;
import io.github.sudoitir.rahdar.feature.sets.Planned;
import io.github.sudoitir.rahdar.feature.sets.Planned.Change;
import io.github.sudoitir.rahdar.feature.sets.Planned.State;
import io.github.sudoitir.rahdar.feature.sets.SetKind;
import io.github.sudoitir.rahdar.feature.sets.SetPlace;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Notification channels in a set. They are the installation's, on no cluster. A secret is named and never written, and
 * a plan says of one only that it will be set; of an address it shows the host, as the rest can hold a token.
 */
@Component
@RequiredArgsConstructor
class ChannelSetKind implements SetKind<ChannelEntry> {

    static final String SECTION = "channels";

    private static final String URL = "url";
    private static final String CONFIG = "config.";
    private static final String TO = "to";
    static final String SECRET_STORED =
            "The channel has a secret. A plan cannot tell whether it is the one the reference names.";

    enum Kind {
        WEBHOOK(URL),
        SLACK(),
        TEAMS(),
        PAGERDUTY(URL),
        EMAIL("host", "port", "security", "username", "from", TO, "subjectPrefix");

        private final Set<String> config;

        Kind(String... config) {
            this.config = Set.of(config);
        }
    }

    record ChannelEntry(
            @NotBlank @Size(max = 200) String name,
            @NotNull Kind kind,
            Boolean enabled,
            @Valid ChannelConfig config,
            @Valid SecretReference secret) {

        /** What is declared of the configuration, by its stored name; a list is a list. */
        Map<String, Object> declared() {
            Map<String, Object> fields = new LinkedHashMap<>();
            if (config != null) {
                fields.put(URL, config.url());
                fields.put("host", config.host());
                fields.put("port", config.port());
                fields.put("security", config.security());
                fields.put("username", config.username());
                fields.put("from", config.from());
                fields.put(TO, config.to());
                fields.put("subjectPrefix", config.subjectPrefix());
                fields.values().removeIf(Objects::isNull);
            }
            return fields;
        }
    }

    record ChannelConfig(
            @Size(min = 1, max = 2000) String url,
            @Size(min = 1, max = 255) String host,
            @Min(1) @Max(65_535) Integer port,
            @Size(min = 1) String security,
            @Size(min = 1) String username,
            @Size(min = 1) String from,
            List<String> to,
            @Size(min = 1) String subjectPrefix) {}

    /** Where the secret is; the secret itself has no field, so it is refused. */
    record SecretReference(
            @NotNull @Pattern(
                    regexp = "[A-Za-z0-9][A-Za-z0-9/_.-]{0,199}",
                    message = "must be a name of letters, digits, dots, slashes, underscores and hyphens")
            String ref) {}

    private final NotificationChannelRepository channels;
    private final ChannelConfigValidator validator;
    private final PermissionResolver permissions;
    private final ObjectMapper json;

    @Override
    public String section() {
        return SECTION;
    }

    @Override
    public String noun() {
        return "channel";
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public Class<ChannelEntry> entryType() {
        return ChannelEntry.class;
    }

    @Override
    public boolean onCluster() {
        return false;
    }

    @Override
    public String name(ChannelEntry entry) {
        return entry.name();
    }

    @Override
    public void check(ChannelEntry entry, Mistakes mistakes) {
        entry.declared().keySet().stream()
                .filter(field -> !entry.kind().config.contains(field))
                .forEach(field ->
                        mistakes.add(CONFIG + field, "A " + entry.kind() + " channel has no such field. Remove it."));
        String url = entry.config() == null ? null : entry.config().url();
        if (url != null) {
            URI address = address(url);
            if (address == null || address.getHost() == null) {
                mistakes.add(CONFIG + URL, "It must be an https address.");
            } else if (address.getUserInfo() != null || address.getQuery() != null) {
                mistakes.add(CONFIG + URL, "It must not hold a user, a password or a query, which can be secrets.");
            }
        }
    }

    @Override
    public List<Planned> plan(SetPlace place, List<Declared<ChannelEntry>> entries) {
        if (!permissions.can(AlertPermissions.ALERT_READ)) {
            Planned unread = Planned.forbidden(
                    List.of(),
                    "You may not read notification channels. Ask for " + AlertPermissions.ALERT_READ
                            + " on the whole installation.");
            return entries.stream().map(_ -> unread).toList();
        }
        Map<String, NotificationChannelEntity> stored = channels.findAllByOrderByName().stream()
                .collect(Collectors.toMap(NotificationChannelEntity::getName, Function.identity()));
        boolean mayWrite = permissions.can(AlertPermissions.ALERT_WRITE);
        return entries.stream()
                .map(e -> plan(e.entry(), stored.get(e.entry().name()), mayWrite))
                .toList();
    }

    private Planned plan(ChannelEntry entry, NotificationChannelEntity stored, boolean mayWrite) {
        List<Change> changes = new ArrayList<>();
        if (stored == null) {
            changes.add(new Change("kind", null, entry.kind().name()));
        } else if (!stored.getKind().equals(entry.kind().name())) {
            changes.add(new Change("kind", stored.getKind(), entry.kind().name()));
            return mayWrite
                    ? Planned.blocked(changes, "A channel keeps its kind. Declare it under another name.")
                    : lacking(changes);
        }
        if (entry.enabled() != null && (stored == null || stored.isEnabled() != entry.enabled())) {
            changes.add(new Change(
                    "enabled",
                    stored == null ? null : String.valueOf(stored.isEnabled()),
                    String.valueOf(entry.enabled())));
        }
        ObjectNode config = stored == null ? json.createObjectNode() : (ObjectNode) json.readTree(stored.getConfig());
        entry.declared().forEach((field, value) -> {
            JsonNode before = config.get(field);
            JsonNode after = json.valueToTree(value);
            if (!after.equals(before)) {
                changes.add(change(field, before, after));
                config.set(field, after);
            }
        });
        boolean secretStored = stored != null && stored.getSealed() != null;
        if (entry.secret() != null && !secretStored) {
            changes.add(new Change("secret", null, "will be set"));
        }
        List<String> notes = entry.secret() != null && secretStored ? List.of(SECRET_STORED) : List.of();
        if (changes.isEmpty()) {
            return new Planned(State.UNCHANGED, List.of(), null, notes, List.of(), null);
        }
        if (!mayWrite) {
            return lacking(changes);
        }
        String written = json.writeValueAsString(config);
        try {
            validator.validate(entry.kind().name(), written, null, secretStored || entry.secret() != null);
        } catch (IllegalArgumentException e) {
            return Planned.blocked(changes, "The channel would be refused: " + e.getMessage() + ".")
                    .withDetail(written);
        }
        return (stored == null
                        ? Planned.create(changes, notes, "notification-channel.create")
                        : Planned.change(changes, notes, List.of("notification-channel.update")))
                .withDetail(written);
    }

    private static Planned lacking(List<Change> changes) {
        return Planned.forbidden(changes, "You need " + AlertPermissions.ALERT_WRITE + " on the whole installation.");
    }

    private static Change change(String field, JsonNode before, JsonNode after) {
        if (!URL.equals(field)) {
            return new Change(CONFIG + field, shown(before), shown(after));
        }
        String was = before == null ? null : host(before);
        String is = host(after);
        return new Change(CONFIG + field, was, is.equals(was) ? is + " (another path)" : is);
    }

    private static String shown(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        return value.isArray()
                ? value.valueStream().map(JsonNode::asString).collect(Collectors.joining(", "))
                : value.asString();
    }

    private static String host(JsonNode url) {
        URI address = address(url.asString());
        return address == null || address.getHost() == null ? "an address" : address.getHost();
    }

    private static URI address(String url) {
        try {
            return URI.create(url.trim());
        } catch (IllegalArgumentException _) {
            return null;
        }
    }
}
