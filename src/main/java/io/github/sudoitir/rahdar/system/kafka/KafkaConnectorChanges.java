package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.openbroker.Status;
import io.github.sudoitir.openbroker.kafka.connect.ConfigChange;
import io.github.sudoitir.openbroker.kafka.connect.ConfigEdit;
import io.github.sudoitir.openbroker.kafka.connect.ConfigValue;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorControl;
import io.github.sudoitir.openbroker.kafka.connect.ConnectorPreview;
import io.github.sudoitir.openbroker.operation.Precondition;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorActionRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorActionResult;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorChangeRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorConfigRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorCreateRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorDetail;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaConnectViews.ConnectorPreviewView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Creates, changes, deletes and controls Connect connectors (ADR-0265): after a preview built from Connect's own
 * validation, held for approval where a policy says so, and audited with masked values. A secret travels in the
 * parameters as {@code secretSet}, which an approver is never shown, and is never in a preview, an audit row or a
 * message. Releasing a held change checks the etag again.
 */
@Service
@RequiredArgsConstructor
public class KafkaConnectorChanges {

    static final String APPLIED = "applied";
    static final String PARTIAL = "partial";
    static final String FAILED = "failed";
    static final String CREATE = "create";
    static final String UPDATE = "update";
    static final String DELETE = "delete";
    static final String PAUSE = "pause";
    static final String RESUME = "resume";
    static final String RESTART = "restart";

    /**
     * The parameters of {@code kafka.connector.change}. {@code set} holds the settings an approver may read,
     * {@code secretSet} the ones the driver masks (redacted from what an approver sees) and {@code before} what the
     * requester read for the settings in {@code set} and {@code remove}.
     */
    public record ConnectorChangeParams(
            UUID clusterId,
            String action,
            String name,
            Map<String, String> set,
            Map<String, String> secretSet,
            List<String> remove,
            Map<String, String> before,
            String etag) {

        /** The values are never printed. */
        @Override
        public String toString() {
            return "ConnectorChangeParams[clusterId=" + clusterId + ", action=" + action + ", name=" + name + ", set="
                    + set.keySet() + ", secretSet=" + secretSet.keySet() + ", remove=" + remove + "]";
        }
    }

    /** The parameters of {@code kafka.connector.control}. */
    public record ConnectorControlParams(
            UUID clusterId, String name, String action, boolean includeTasks, boolean onlyFailed, String etag) {}

    private final KafkaConnectors connectors;
    private final ClusterAccessGuard access;
    private final OperationGate gate;
    private final AuditService audit;
    private final ActorResolver actors;

    // ---- previews -----------------------------------------------------------------------------------------------

    public ConnectorPreviewView previewCreate(UUID clusterId, ConnectorCreateRequest request) {
        requireWrite(clusterId);
        return createPreview(clusterId, request).view();
    }

    public ConnectorPreviewView previewUpdate(UUID clusterId, String name, ConnectorConfigRequest request) {
        requireWrite(clusterId);
        return updatePreview(clusterId, name, withoutKept(clusterId, name, request))
                .view();
    }

    public ConnectorPreviewView previewAction(UUID clusterId, String name, ConnectorActionRequest request) {
        requireWrite(clusterId);
        return actionPreview(clusterId, name, request).view();
    }

    /**
     * A preview with the driver's own answer kept for the change that applies it. Its {@code etag} is what the parameters
     * hold and the write is made against; it never leaves the server, where the view's stands for it.
     */
    record Previewed(ConnectorPreviewView view, ConnectorPreview driver) {

        String etag() {
            return driver.preview().etag();
        }
    }

    private Previewed createPreview(UUID clusterId, ConnectorCreateRequest request) {
        String name = required("name", request.name());
        Map<String, String> config = request.config() == null ? Map.of() : request.config();
        config.forEach((key, value) -> {
            if (value == null || standsForASecret(key, value)) {
                throw notAValue(key, "Send the whole value.");
            }
        });
        ConnectorPreview p = connectors.call(
                clusterId,
                e -> KafkaConnectors.without(e, KafkaConnectors.hiddenOf(config)),
                c -> c.previewCreate(name, config));
        return new Previewed(connectors.previewView(clusterId, CREATE, name, List.of(), p, false), p);
    }

    private Previewed updatePreview(UUID clusterId, String name, ConnectorConfigRequest request) {
        ConfigEdit edit = edit(request.set(), request.remove());
        List<String> sent = List.copyOf(edit.set().values());
        ConnectorPreview p = connectors.call(
                clusterId,
                e -> new ConnectWords(connectors.hiddenNow(clusterId, name), sent).in(e),
                c -> c.previewUpdate(name, edit));
        return new Previewed(connectors.previewView(clusterId, UPDATE, name, sent, p, true), p);
    }

    private Previewed actionPreview(UUID clusterId, String name, ConnectorActionRequest request) {
        String action = action(request.action());
        if (DELETE.equals(action)) {
            ConnectorPreview p = connectors.call(clusterId, c -> c.previewDelete(name));
            return new Previewed(connectors.previewView(clusterId, DELETE, name, List.of(), p, true), p);
        }
        ConnectorControl control = control(action, request.includeTasks(), request.onlyFailed());
        ConnectorPreview p = connectors.call(clusterId, c -> c.previewControl(name, control));
        return new Previewed(connectors.previewView(clusterId, action, name, List.of(), p, RESTART.equals(action)), p);
    }

    // ---- applies ------------------------------------------------------------------------------------------------

    public ConnectorDetail applyCreate(UUID clusterId, ConnectorCreateRequest request) {
        requireWrite(clusterId);
        Previewed previewed = createPreview(clusterId, request);
        requireShown(request.etag(), previewed);
        return changed(createParams(clusterId, request, previewed));
    }

    private static ConnectorChangeParams createParams(
            UUID clusterId, ConnectorCreateRequest request, Previewed previewed) {
        Map<String, String> set = new TreeMap<>();
        Map<String, String> secretSet = new TreeMap<>();
        split(request.config(), previewed.driver(), set, secretSet);
        return new ConnectorChangeParams(
                clusterId, CREATE, request.name(), set, secretSet, List.of(), Map.of(), previewed.etag());
    }

    public ConnectorDetail applyUpdate(UUID clusterId, String name, ConnectorConfigRequest given) {
        requireWrite(clusterId);
        ConnectorConfigRequest request = withoutKept(clusterId, name, given);
        Previewed previewed = updatePreview(clusterId, name, request);
        requireShown(request.etag(), previewed);
        return changed(updateParams(clusterId, name, request, previewed));
    }

    private static ConnectorChangeParams updateParams(
            UUID clusterId, String name, ConnectorConfigRequest request, Previewed previewed) {
        Map<String, String> set = new TreeMap<>();
        Map<String, String> secretSet = new TreeMap<>();
        split(request.set(), previewed.driver(), set, secretSet);
        return new ConnectorChangeParams(
                clusterId,
                UPDATE,
                name,
                set,
                secretSet,
                request.remove() == null ? List.of() : request.remove(),
                shownBefore(previewed.driver()),
                previewed.etag());
    }

    private static ConnectorChangeParams deleteParams(UUID clusterId, String name, Previewed previewed) {
        return new ConnectorChangeParams(
                clusterId,
                DELETE,
                name,
                Map.of(),
                Map.of(),
                List.of(),
                shownBefore(previewed.driver()),
                previewed.etag());
    }

    private static ConnectorControlParams controlParams(
            UUID clusterId, String name, String action, ConnectorActionRequest request, Previewed previewed) {
        return new ConnectorControlParams(
                clusterId,
                name,
                action,
                Boolean.TRUE.equals(request.includeTasks()),
                Boolean.TRUE.equals(request.onlyFailed()),
                previewed.etag());
    }

    /** A delete, a pause, a resume or a restart. The connector comes back, but for a delete. */
    public ConnectorActionResult applyAction(UUID clusterId, String name, ConnectorActionRequest request) {
        requireWrite(clusterId);
        String action = action(request.action());
        Previewed previewed = actionPreview(clusterId, name, request);
        requireShown(request.etag(), previewed);
        if (DELETE.equals(action)) {
            changed(deleteParams(clusterId, name, previewed));
            return new ConnectorActionResult(action, name, null, APPLIED, List.of());
        }
        ConnectorDetail detail = controlled(controlParams(clusterId, name, action, request, previewed));
        List<String> notes = unsettled(action, detail);
        return new ConnectorActionResult(action, name, detail, outcomeOf(action, detail, notes), notes);
    }

    // ---- the parameters, for a connector as it is now ---------------------------------------------------------------

    ConnectorChangeParams planCreate(UUID clusterId, String name, Map<String, String> config) {
        requireWrite(clusterId);
        ConnectorCreateRequest request = new ConnectorCreateRequest(name, config, null);
        Previewed previewed = createPreview(clusterId, request);
        requireValid(previewed);
        return createParams(clusterId, request, previewed);
    }

    ConnectorChangeParams planUpdate(UUID clusterId, String name, Map<String, String> set, List<String> remove) {
        requireWrite(clusterId);
        ConnectorConfigRequest request = withoutKept(clusterId, name, new ConnectorConfigRequest(set, remove, null));
        Previewed previewed = updatePreview(clusterId, name, request);
        requireValid(previewed);
        return updateParams(clusterId, name, request, previewed);
    }

    ConnectorChangeParams planDelete(UUID clusterId, String name) {
        requireWrite(clusterId);
        Previewed previewed = actionPreview(clusterId, name, new ConnectorActionRequest(DELETE, null, null, null));
        requireValid(previewed);
        return deleteParams(clusterId, name, previewed);
    }

    ConnectorControlParams planControl(
            UUID clusterId, String name, String action, Boolean includeTasks, Boolean onlyFailed) {
        requireWrite(clusterId);
        String what = action(action);
        ConnectorActionRequest request = new ConnectorActionRequest(what, includeTasks, onlyFailed, null);
        Previewed previewed = actionPreview(clusterId, name, request);
        requireValid(previewed);
        return controlParams(clusterId, name, what, request, previewed);
    }

    // ---- the gated operations -----------------------------------------------------------------------------------

    public Effect estimate(ConnectorChangeParams p) {
        Previewed previewed = previewOf(p);
        return new Effect(
                Math.max(1, previewed.view().tasks().size()),
                "tasks",
                previewed.etag(),
                String.join(" ", previewed.view().words()));
    }

    public void replay(ConnectorChangeParams p) {
        runChange(p);
    }

    public Effect estimate(ConnectorControlParams p) {
        ConnectorActionRequest request = request(p);
        Previewed previewed = actionPreview(p.clusterId(), p.name(), request);
        return new Effect(
                Math.max(1, previewed.view().tasks().size()),
                "tasks",
                previewed.etag(),
                String.join(" ", previewed.view().words()));
    }

    public void replay(ConnectorControlParams p) {
        runControl(p);
    }

    @Gated("kafka.connector.change")
    private ConnectorDetail changed(ConnectorChangeParams p) {
        return gate.run(Operation.of(p), () -> runChange(p));
    }

    @Gated("kafka.connector.control")
    private ConnectorDetail controlled(ConnectorControlParams p) {
        return gate.run(Operation.of(p), () -> runControl(p));
    }

    private Previewed previewOf(ConnectorChangeParams p) {
        requireWrite(p.clusterId());
        Map<String, String> all = new LinkedHashMap<>(p.set());
        all.putAll(p.secretSet());
        return switch (p.action()) {
            case CREATE -> createPreview(p.clusterId(), new ConnectorCreateRequest(p.name(), all, p.etag()));
            case UPDATE -> {
                requireNoMask(p.clusterId(), p.name(), all);
                yield updatePreview(p.clusterId(), p.name(), new ConnectorConfigRequest(all, p.remove(), p.etag()));
            }
            default -> actionPreview(p.clusterId(), p.name(), new ConnectorActionRequest(DELETE, null, null, p.etag()));
        };
    }

    private ConnectorDetail runChange(ConnectorChangeParams p) {
        Previewed previewed = previewOf(p);
        require(p.etag(), previewed);
        Map<String, String> all = new LinkedHashMap<>(p.set());
        all.putAll(p.secretSet());
        AuditEvent event = audit.begin(
                actors.resolve(),
                p.action().toUpperCase(Locale.ROOT) + "_CONNECTOR",
                "CONNECTOR",
                p.name(),
                p.clusterId(),
                null,
                auditDetail(p.action(), p.name(), previewed.view().changes()),
                false);
        // A new connector holds nothing that a value could be a guess at.
        List<String> sent = UPDATE.equals(p.action()) ? List.copyOf(all.values()) : List.of();
        UnaryOperator<BrokerException> said = e -> {
            List<String> hidden = hidden(e, p.clusterId(), p.name(), previewed);
            return DELETE.equals(p.action())
                    ? KafkaConnectors.without(e, hidden)
                    : new ConnectWords(hidden, sent).in(e);
        };
        try {
            Precondition etag = Precondition.ifMatch(p.etag());
            ConnectorDetail detail = null;
            switch (p.action()) {
                case CREATE ->
                    detail = connectors.view(
                            p.clusterId(), connectors.call(p.clusterId(), said, c -> c.create(p.name(), all, etag)));
                case UPDATE ->
                    detail = connectors.view(
                            p.clusterId(),
                            connectors.call(
                                    p.clusterId(),
                                    said,
                                    c -> c.update(p.name(), new ConfigEdit(all, Set.copyOf(p.remove())), etag)));
                default ->
                    connectors.call(p.clusterId(), said, c -> {
                        c.delete(p.name(), etag);
                        return Boolean.TRUE;
                    });
            }
            audit.finish(event, false, 1, null, outcome(detail));
            return detail;
        } catch (RuntimeException e) {
            failed(event, e);
            throw e;
        }
    }

    private ConnectorDetail runControl(ConnectorControlParams p) {
        requireWrite(p.clusterId());
        Previewed previewed = actionPreview(p.clusterId(), p.name(), request(p));
        require(p.etag(), previewed);
        AuditEvent event = audit.begin(
                actors.resolve(),
                p.action().toUpperCase(Locale.ROOT) + "_CONNECTOR",
                "CONNECTOR",
                p.name(),
                p.clusterId(),
                null,
                auditDetail(p.action(), p.name(), List.of()),
                false);
        try {
            ConnectorControl control = control(p.action(), p.includeTasks(), p.onlyFailed());
            ConnectorDetail detail = connectors.view(
                    p.clusterId(),
                    connectors.call(
                            p.clusterId(),
                            e -> KafkaConnectors.without(e, hidden(e, p.clusterId(), p.name(), previewed)),
                            c -> c.control(p.name(), control, Precondition.ifMatch(p.etag()))));
            List<String> notes = unsettled(p.action(), detail);
            Map<String, Object> out = outcome(detail);
            if (!notes.isEmpty()) {
                out.put("notes", notes);
            }
            audit.finish(
                    event,
                    !notes.isEmpty(),
                    1,
                    notes.isEmpty() ? null : SecretRedactor.redact(String.join(" ", notes)),
                    out);
            return detail;
        } catch (RuntimeException e) {
            failed(event, e);
            throw e;
        }
    }

    /** A change that Connect did not confirm is in doubt; every other failure changed nothing. */
    private void failed(AuditEvent event, RuntimeException e) {
        String why = SecretRedactor.redact(e.getMessage());
        if (e instanceof KafkaProblemException problem && KafkaProblems.CONNECTOR_IN_DOUBT.equals(problem.type())) {
            audit.inDoubt(event, why);
        } else {
            audit.fail(event, why);
        }
    }

    /**
     * Applied when the connector reads as the action leaves it; failed when nothing did (a pause that left it running,
     * a restart or resume that left the connector, or every task, failed); partial when some tasks came back.
     */
    static String outcomeOf(String action, ConnectorDetail detail, List<String> notes) {
        if (notes.isEmpty()) {
            return APPLIED;
        }
        boolean allTasksFailed =
                !detail.tasks().isEmpty() && detail.tasks().stream().allMatch(t -> "failed".equals(t.state()));
        boolean nothing = PAUSE.equals(action) || "failed".equals(detail.state()) || allTasksFailed;
        return nothing ? FAILED : PARTIAL;
    }

    /**
     * What does not read as the action leaves it: a restart or resume that leaves the connector or a task failed, a
     * pause that leaves the connector running. A task that is still starting is not a failure, so it is not listed.
     */
    static List<String> unsettled(String action, ConnectorDetail detail) {
        List<String> notes = new ArrayList<>();
        if (PAUSE.equals(action)) {
            if (!"paused".equals(detail.state())) {
                notes.add("The connector is " + detail.state() + ", not paused.");
            }
            return notes;
        }
        if ("failed".equals(detail.state())) {
            notes.add("The connector is still failed.");
        }
        detail.tasks().stream()
                .filter(t -> "failed".equals(t.state()))
                .forEach(t -> notes.add("Task " + t.id() + " is still failed"
                        + (t.trace() == null
                                ? "."
                                : ": "
                                        + KafkaConnectors.safe(
                                                t.trace().lines().findFirst().orElse(""), KafkaConnectors.MAX_LINE)
                                        + ".")));
        return notes;
    }

    // ---- values that were hidden ----

    /** What the words of a failed change may not repeat. Of the settings that stay, only a refusal of the settings speaks. */
    private List<String> hidden(BrokerException e, UUID clusterId, String name, Previewed previewed) {
        List<String> hidden =
                new ArrayList<>(KafkaConnectors.hiddenIn(previewed.driver().changes()));
        if (e.status() == Status.INVALID_ARGUMENT) {
            hidden.addAll(connectors.hiddenNow(clusterId, name));
        }
        return hidden;
    }

    /**
     * The edit without the settings that came back as they were shown, so that their stored value stays. A mask in any other
     * value is refused: written as it is, it would take the place of the secret.
     */
    private ConnectorConfigRequest withoutKept(UUID clusterId, String name, ConnectorConfigRequest request) {
        Map<String, String> given = request.set();
        if (given == null || given.values().stream().noneMatch(v -> v == null || v.contains(SecretRedactor.MASK))) {
            return request;
        }
        List<String> remove = request.remove() == null ? List.of() : request.remove();
        remove.stream().filter(given::containsKey).findFirst().ifPresent(key -> {
            throw new IllegalArgumentException("A setting is set or removed, not both: " + key);
        });
        Map<String, ConfigValue> stored =
                connectors.call(clusterId, c -> c.connector(name)).config();
        Map<String, String> set = new LinkedHashMap<>();
        given.forEach((key, value) -> {
            ConfigValue now = stored.get(key);
            if (KafkaConnectors.hides(key, now) && Objects.equals(value, KafkaConnectors.shown(key, now))) {
                return;
            }
            if (value == null || masks(key, value, now)) {
                throw notAValue(key, "Send the whole value, or leave the setting out to keep it.");
            }
            set.put(key, value);
        });
        if (set.isEmpty() && remove.isEmpty()) {
            throw new IllegalArgumentException(
                    "Nothing changes: every value was sent as it is shown, and those keep what is stored.");
        }
        return new ConnectorConfigRequest(set, request.remove(), request.etag());
    }

    /** For a change that an earlier release held: it took a mask for a value, which would now be written over the secret. */
    private void requireNoMask(UUID clusterId, String name, Map<String, String> set) {
        if (set.values().stream().noneMatch(value -> value.contains(SecretRedactor.MASK))) {
            return;
        }
        Map<String, ConfigValue> stored =
                connectors.call(clusterId, c -> c.connector(name)).config();
        set.forEach((key, value) -> {
            if (masks(key, value, stored.get(key))) {
                throw notAValue(key, "Ask for the change again with the whole value.");
            }
        });
    }

    /** Whether the value has the mask where the setting holds, or would hold, a secret; not when it is what is stored. */
    private static boolean masks(String key, String value, ConfigValue now) {
        boolean hidden = KafkaConnectors.hides(key, now);
        boolean asStored = !hidden
                && now instanceof ConfigValue.Plain plain
                && plain.value().equals(value);
        return !asStored && (hidden && value.contains(SecretRedactor.MASK) || standsForASecret(key, value));
    }

    /**
     * Whether the mask is where a secret would be. A private key reads as the mask alone whatever its setting is called, so
     * only a transform, which may be told to write that word, takes it as a value like any other.
     */
    private static boolean standsForASecret(String key, String value) {
        if (!value.contains(SecretRedactor.MASK)) {
            return false;
        }
        if (!key.startsWith("transforms.")) {
            return true;
        }
        String filled = value.replace(SecretRedactor.MASK, "x0x0x0x0x0");
        return SecretRedactor.isCredentialKey(key) || !filled.equals(SecretRedactor.redact(filled));
    }

    private static KafkaProblemException notAValue(String key, String next) {
        return new KafkaProblemException(
                KafkaProblems.INVALID_CONNECTOR_CONFIG, "The value of " + key + " is hidden or missing. " + next);
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private void requireWrite(UUID clusterId) {
        access.requireClusterOrForbid(clusterId, KafkaModule.CONNECTOR_WRITE);
    }

    /** For who sends the etag that a preview showed. */
    private static void requireShown(String given, Previewed previewed) {
        KafkaEtags.require(given, previewed.view().etag());
        requireValid(previewed);
    }

    /** For the parameters, which hold the driver's own etag, those that an earlier release held as well. */
    private static void require(String held, Previewed previewed) {
        KafkaEtags.require(held, previewed.etag());
        requireValid(previewed);
    }

    private static void requireValid(Previewed previewed) {
        if (!previewed.view().valid()) {
            throw new KafkaProblemException(
                    KafkaProblems.INVALID_CONNECTOR_CONFIG,
                    previewed.view().errors().stream()
                            .map(e -> e.key() + ": " + e.message())
                            .reduce((a, b) -> a + " " + b)
                            .orElse("Connect refused the settings."));
        }
    }

    /** The settings the driver masks go to {@code secretSet}; every other one is shown to an approver. */
    private static void split(
            Map<String, String> given,
            ConnectorPreview preview,
            Map<String, String> set,
            Map<String, String> secretSet) {
        if (given == null) {
            return;
        }
        Set<String> masked = new HashSet<>();
        for (ConfigChange change : preview.changes()) {
            if (change.after().orElse(null) instanceof ConfigValue.Masked) {
                masked.add(change.key());
            }
        }
        given.forEach((key, value) -> (masked.contains(key) ? secretSet : set).put(key, value));
    }

    /** What the requester read for each setting a change touches; of a secret, only that there is one. */
    static Map<String, String> shownBefore(ConnectorPreview preview) {
        Map<String, String> before = new TreeMap<>();
        for (ConfigChange change : preview.changes()) {
            if (change.before().orElse(null) instanceof ConfigValue.Plain plain) {
                before.put(change.key(), plain.value());
            } else if (change.before().orElse(null) instanceof ConfigValue.Reference ref) {
                before.put(change.key(), ref.text());
            } else if (change.before().orElse(null) instanceof ConfigValue.Masked) {
                before.put(change.key(), ChangedRows.SECRET);
            }
        }
        return before;
    }

    /**
     * A setting as it may be kept and shown. A connector declares only some of its secrets as such, so what a name or
     * a value gives away as one is masked too.
     */
    static String settingText(String key, String value) {
        return value != null && SecretRedactor.isCredentialKey(key)
                ? SecretRedactor.MASK
                : SecretRedactor.redact(value);
    }

    /** The changes with a secret reading {@code set}, {@code changed}, {@code unchanged} or {@code removed}. */
    static Map<String, Object> auditDetail(String action, String name, List<ConnectorChangeRow> rows) {
        List<Map<String, Object>> changes = new ArrayList<>();
        for (ConnectorChangeRow row : rows) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", row.key());
            entry.put("masked", row.masked());
            if (KafkaConnectors.wholeSecret(row)) {
                entry.put(
                        "value",
                        switch (row.change()) {
                            case "added" -> "set";
                            case "removed" -> "removed";
                            case "changed" -> "changed";
                            default -> "unchanged";
                        });
            } else {
                DisplayRow said = ChangedRows.said(
                        new DisplayRow(row.key(), row.before(), row.after()), value -> settingText(row.key(), value));
                entry.put("before", said.from());
                entry.put("after", said.to());
            }
            changes.add(entry);
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("action", action);
        detail.put("name", name);
        detail.put("changes", changes);
        return detail;
    }

    private static Map<String, Object> outcome(ConnectorDetail detail) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (detail == null) {
            out.put("deleted", true);
            return out;
        }
        out.put("state", detail.state());
        out.put(
                "tasks",
                detail.tasks().stream()
                        .map(t -> Map.of("id", t.id(), "state", t.state()))
                        .toList());
        return out;
    }

    static ConfigEdit edit(Map<String, String> set, List<String> remove) {
        Map<String, String> sets = set == null ? Map.of() : set;
        List<String> removals = remove == null ? List.of() : remove;
        if (sets.isEmpty() && removals.isEmpty()) {
            throw new IllegalArgumentException("A connector change sets or removes at least one setting.");
        }
        return new ConfigEdit(sets, Set.copyOf(removals));
    }

    static String action(String given) {
        String action = given == null ? "" : given.toLowerCase(Locale.ROOT);
        if (!Set.of(PAUSE, RESUME, RESTART, DELETE).contains(action)) {
            throw new IllegalArgumentException("An action is pause, resume, restart or delete.");
        }
        return action;
    }

    static ConnectorControl control(String action, Boolean includeTasks, Boolean onlyFailed) {
        return switch (action) {
            case PAUSE -> new ConnectorControl.Pause();
            case RESUME -> new ConnectorControl.Resume();
            case RESTART ->
                new ConnectorControl.Restart(Boolean.TRUE.equals(includeTasks), Boolean.TRUE.equals(onlyFailed));
            // Never a restart by default: it would interrupt a connector nobody asked to touch.
            default -> throw new IllegalArgumentException("A connector is paused, resumed or restarted.");
        };
    }

    private static ConnectorActionRequest request(ConnectorControlParams p) {
        return new ConnectorActionRequest(p.action(), p.includeTasks(), p.onlyFailed(), p.etag());
    }

    private static String required(String field, String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required.");
        }
        return value;
    }
}
