package io.github.sudoitir.rahdar.system.kafka;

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
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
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

    /** Stands for the value of a secret that is set. */
    static final String NOT_SHOWN = "a secret, not shown";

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
            return "ConnectorChangeParams[clusterId=" + clusterId + ", action=" + action + ", name=" + name
                    + ", set=" + set.keySet() + ", secretSet=" + secretSet.keySet() + ", remove=" + remove
                    + ", etag=" + etag + "]";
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
        return updatePreview(clusterId, name, request).view();
    }

    public ConnectorPreviewView previewAction(UUID clusterId, String name, ConnectorActionRequest request) {
        requireWrite(clusterId);
        return actionPreview(clusterId, name, request).view();
    }

    /** A preview with the driver's own answer kept for the change that applies it. */
    record Previewed(ConnectorPreviewView view, ConnectorPreview driver) {}

    private Previewed createPreview(UUID clusterId, ConnectorCreateRequest request) {
        String name = required("name", request.name());
        Map<String, String> config = request.config() == null ? Map.of() : request.config();
        ConnectorPreview p = connectors.call(clusterId, c -> c.previewCreate(name, config));
        return new Previewed(KafkaConnectors.previewView(CREATE, name, p, false), p);
    }

    private Previewed updatePreview(UUID clusterId, String name, ConnectorConfigRequest request) {
        ConfigEdit edit = edit(request.set(), request.remove());
        ConnectorPreview p = connectors.call(clusterId, c -> c.previewUpdate(name, edit));
        return new Previewed(KafkaConnectors.previewView(UPDATE, name, p, true), p);
    }

    private Previewed actionPreview(UUID clusterId, String name, ConnectorActionRequest request) {
        String action = action(request.action());
        if (DELETE.equals(action)) {
            ConnectorPreview p = connectors.call(clusterId, c -> c.previewDelete(name));
            return new Previewed(KafkaConnectors.previewView(DELETE, name, p, true), p);
        }
        ConnectorControl control = control(action, request.includeTasks(), request.onlyFailed());
        ConnectorPreview p = connectors.call(clusterId, c -> c.previewControl(name, control));
        return new Previewed(KafkaConnectors.previewView(action, name, p, RESTART.equals(action)), p);
    }

    // ---- applies ------------------------------------------------------------------------------------------------

    public ConnectorDetail applyCreate(UUID clusterId, ConnectorCreateRequest request) {
        requireWrite(clusterId);
        Previewed previewed = createPreview(clusterId, request);
        require(request.etag(), previewed);
        Map<String, String> set = new TreeMap<>();
        Map<String, String> secretSet = new TreeMap<>();
        split(request.config(), previewed.driver(), set, secretSet);
        return changed(new ConnectorChangeParams(
                clusterId, CREATE, request.name(), set, secretSet, List.of(), Map.of(), request.etag()));
    }

    public ConnectorDetail applyUpdate(UUID clusterId, String name, ConnectorConfigRequest request) {
        requireWrite(clusterId);
        Previewed previewed = updatePreview(clusterId, name, request);
        require(request.etag(), previewed);
        Map<String, String> set = new TreeMap<>();
        Map<String, String> secretSet = new TreeMap<>();
        split(request.set(), previewed.driver(), set, secretSet);
        return changed(new ConnectorChangeParams(
                clusterId,
                UPDATE,
                name,
                set,
                secretSet,
                request.remove() == null ? List.of() : request.remove(),
                shownBefore(previewed.driver()),
                request.etag()));
    }

    /** A delete, a pause, a resume or a restart. The connector comes back, but for a delete. */
    public ConnectorActionResult applyAction(UUID clusterId, String name, ConnectorActionRequest request) {
        requireWrite(clusterId);
        String action = action(request.action());
        Previewed previewed = actionPreview(clusterId, name, request);
        require(request.etag(), previewed);
        if (DELETE.equals(action)) {
            changed(new ConnectorChangeParams(
                    clusterId,
                    DELETE,
                    name,
                    Map.of(),
                    Map.of(),
                    List.of(),
                    shownBefore(previewed.driver()),
                    request.etag()));
            return new ConnectorActionResult(action, name, null, APPLIED, List.of());
        }
        ConnectorDetail detail = controlled(new ConnectorControlParams(
                clusterId,
                name,
                action,
                Boolean.TRUE.equals(request.includeTasks()),
                Boolean.TRUE.equals(request.onlyFailed()),
                request.etag()));
        List<String> notes = unsettled(action, detail);
        return new ConnectorActionResult(action, name, detail, outcomeOf(action, detail, notes), notes);
    }

    // ---- the gated operations -----------------------------------------------------------------------------------

    public Effect estimate(ConnectorChangeParams p) {
        Previewed previewed = previewOf(p);
        return new Effect(
                Math.max(1, previewed.view().tasks().size()),
                "tasks",
                previewed.view().etag(),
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
                previewed.view().etag(),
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
            case UPDATE ->
                updatePreview(p.clusterId(), p.name(), new ConnectorConfigRequest(all, p.remove(), p.etag()));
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
        try {
            Precondition etag = Precondition.ifMatch(p.etag());
            ConnectorDetail detail = null;
            switch (p.action()) {
                case CREATE ->
                    detail = KafkaConnectors.detail(connectors.call(p.clusterId(), c -> c.create(p.name(), all, etag)));
                case UPDATE ->
                    detail = KafkaConnectors.detail(connectors.call(
                            p.clusterId(), c -> c.update(p.name(), new ConfigEdit(all, Set.copyOf(p.remove())), etag)));
                default ->
                    connectors.call(p.clusterId(), c -> {
                        c.delete(p.name(), etag);
                        return Boolean.TRUE;
                    });
            }
            audit.finish(event, false, 1, null, outcome(detail));
            return detail;
        } catch (RuntimeException e) {
            audit.fail(event, SecretRedactor.redact(e.getMessage()));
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
            ConnectorDetail detail = KafkaConnectors.detail(
                    connectors.call(p.clusterId(), c -> c.control(p.name(), control, Precondition.ifMatch(p.etag()))));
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
            audit.fail(event, SecretRedactor.redact(e.getMessage()));
            throw e;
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

    // ---- helpers ------------------------------------------------------------------------------------------------

    private void requireWrite(UUID clusterId) {
        access.requireClusterOrForbid(clusterId, KafkaModule.CONNECTOR_WRITE);
    }

    private static void require(String given, Previewed previewed) {
        KafkaEtags.require(given, previewed.view().etag());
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
                before.put(change.key(), NOT_SHOWN);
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
            if (row.masked()) {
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
            default -> new ConnectorControl.Restart(Boolean.TRUE.equals(includeTasks), Boolean.TRUE.equals(onlyFailed));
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
