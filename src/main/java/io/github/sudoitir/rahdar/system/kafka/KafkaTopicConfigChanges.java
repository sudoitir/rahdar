package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.admin.KafkaKinds;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.ResourceId;
import io.github.sudoitir.openbroker.model.ResourcePath;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.operation.Operation.Update;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.WayBack;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedOperations.TopicConfigInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaTopicConfigs.Restore;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigChangeRow;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.ConfigPreview;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Changes or removes a topic's overrides (ADR-0216): after the broker validated the preview, gated and audited. */
@Service
@RequiredArgsConstructor
public class KafkaTopicConfigChanges {

    /** The parameters of {@code destination.update-config}; the etag pins the settings the operator saw. */
    public record ConfigChangeParams(
            UUID clusterId, String topic, Map<String, String> set, List<String> remove, String etag) {}

    private final KafkaTopicConfigs configs;
    private final BrokerGateway gateway;
    private final OperationGate gate;
    private final AuditService audit;
    private final ActorResolver actors;
    private final WayBack wayBack;

    public ConfigPreview apply(UUID clusterId, String topic, ConfigChangeRequest request) {
        ConfigPreview preview = configs.preview(clusterId, topic, request);
        KafkaEtags.require(request.etag(), preview.etag());
        refuseIfInvalid(preview);
        return gated(new ConfigChangeParams(clusterId, topic, request.set(), request.remove(), request.etag()));
    }

    public Effect estimate(ConfigChangeParams p) {
        ConfigPreview preview = configs.preview(p.clusterId(), p.topic(), request(p));
        return new Effect(preview.changes().size(), "settings", preview.etag(), now(preview));
    }

    /** Up to this many settings are named with their value now. */
    private static final int LISTED = 10;

    /** What the change replaces, so nobody overwrites a value they have not seen. A sensitive one is masked. */
    private static String now(ConfigPreview preview) {
        List<ConfigChangeRow> rows = preview.changes();
        String now = rows.stream()
                .limit(LISTED)
                .map(row -> row.name() + " is " + (row.before() == null ? "not set" : row.before()))
                .collect(Collectors.joining(", "));
        return "Now " + now + (rows.size() > LISTED ? ", and " + (rows.size() - LISTED) + " more" : "") + ".";
    }

    /** The settings an approver is shown: each name and its value, a sensitive value masked. */
    String shown(ConfigChangeParams p) {
        if (p.set() == null || p.set().isEmpty()) {
            return "none";
        }
        try {
            return configs.shownValues(p.clusterId(), p.topic(), p.set()).toString();
        } catch (RuntimeException _) {
            // The values are left out rather than shown unmasked when the settings cannot be read.
            return p.set().keySet().toString();
        }
    }

    public void replay(ConfigChangeParams p) {
        run(p);
    }

    @Gated("destination.update-config")
    private ConfigPreview gated(ConfigChangeParams p) {
        return gate.run(Operation.of(p), () -> run(p));
    }

    private ConfigPreview run(ConfigChangeParams p) {
        ConfigPreview preview = configs.preview(p.clusterId(), p.topic(), request(p));
        KafkaEtags.require(p.etag(), preview.etag());
        refuseIfInvalid(preview);
        Restore restore = configs.restore(
                p.clusterId(),
                p.topic(),
                preview.changes().stream().map(ConfigChangeRow::name).toList());
        AuditEvent event = audit.begin(
                actors.resolve(),
                "UPDATE_TOPIC_CONFIG",
                "DESTINATION",
                p.topic(),
                p.clusterId(),
                null,
                Map.of("changes", preview.changes()),
                false);
        try {
            KafkaFailures.call(() -> gateway.cluster(p.clusterId())
                    .operations()
                    .execute(
                            new ResourceId(KafkaKinds.TOPIC, ResourcePath.of(p.topic())),
                            new Update(Attributes.of(KafkaTopicConfigs.patch(request(p)))),
                            Scope.whole())
                    .orThrow());
            audit.finish(event, false, preview.changes().size(), null, Map.of("changes", preview.changes()));
            boolean nothing = restore.set().isEmpty() && restore.remove().isEmpty();
            wayBack.offer(
                    "destination.update-config",
                    nothing ? null : new TopicConfigInput(p.clusterId(), p.topic(), restore.set(), restore.remove()),
                    restore.hidden().isEmpty()
                            ? null
                            : "Rahdar did not keep the value of " + String.join(", ", restore.hidden())
                                    + ", which is secret. Set it again by hand.");
            return preview;
        } catch (RuntimeException e) {
            audit.fail(event, e.getMessage());
            throw e;
        }
    }

    static void refuseIfInvalid(ConfigPreview preview) {
        if (!preview.valid()) {
            throw new ConflictException(
                    KafkaProblems.INVALID_CONFIG,
                    "Nothing was applied. "
                            + preview.changes().stream()
                                    .filter(row -> row.error() != null)
                                    .map(row -> row.name() + ": " + row.error())
                                    .collect(Collectors.joining(" ")));
        }
    }

    private static ConfigChangeRequest request(ConfigChangeParams p) {
        return new ConfigChangeRequest(p.set(), p.remove(), p.etag());
    }
}
