package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.kafka.quota.ClientQuota;
import io.github.sudoitir.openbroker.operation.Precondition;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.WayBack;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.broker.ChangeInDoubtException;
import io.github.sudoitir.rahdar.system.kafka.KafkaPublishedOperations.QuotaInput;
import io.github.sudoitir.rahdar.system.kafka.KafkaQuotas.Previewed;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.EntityPart;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaQuotaViews.QuotaView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;

/**
 * Sets and removes client quotas (ADR-0265): after a preview the broker validated, held for approval where a policy
 * says so, and audited with the limits before and after. Releasing a held change checks the etag again.
 */
@Service
@RequiredArgsConstructor
public class KafkaQuotaChanges {

    /**
     * The parameters of {@code kafka.client-quota.change}; the etag pins the quotas the operator saw and {@code before}
     * is what they read, so an approver sees what the requester saw. Destructive when it lowers or removes a limit or
     * touches a default. The limits are written as text, because a held request is bound to one exact form of its
     * parameters and a floating-point number has none ({@link CanonicalJson}).
     */
    public record QuotaChangeParams(
            UUID clusterId,
            List<EntityPart> entity,

            @JsonSerialize(contentUsing = ToStringSerializer.class)
            Map<String, Double> set,

            List<String> remove,

            @JsonSerialize(contentUsing = ToStringSerializer.class)
            Map<String, Double> before,

            String etag,
            boolean destructive) {}

    private final KafkaQuotas quotas;
    private final OperationGate gate;
    private final AuditService audit;
    private final ActorResolver actors;
    private final WayBack wayBack;

    public QuotaView apply(UUID clusterId, QuotaChangeRequest request) {
        QuotaChangeParams resolved = resolve(clusterId, request);
        KafkaEtags.require(request.etag(), resolved.etag());
        return gated(resolved);
    }

    /** The change as the gate judges it: the state it was read against, and whether it takes anything away. */
    QuotaChangeParams resolve(UUID clusterId, QuotaChangeRequest request) {
        Previewed previewed = quotas.previewOf(clusterId, request);
        refuseIfInvalid(previewed);
        return new QuotaChangeParams(
                clusterId,
                request.entity(),
                request.set() == null ? Map.of() : request.set(),
                request.remove() == null ? List.of() : request.remove(),
                previewed.now(),
                previewed.view().etag(),
                previewed.driver().lowers() || previewed.entity().touchesDefault());
    }

    public Effect estimate(QuotaChangeParams p) {
        Previewed previewed = quotas.previewOf(p.clusterId(), request(p));
        Long count = previewed.view().affectedCount();
        return new Effect(
                count == null ? 0 : count,
                "quotas",
                previewed.view().etag(),
                previewed.view().affectedNote(),
                count == null);
    }

    public void replay(QuotaChangeParams p) {
        run(p);
    }

    @Gated("kafka.client-quota.change")
    private QuotaView gated(QuotaChangeParams p) {
        return gate.run(Operation.of(p), () -> run(p));
    }

    private QuotaView run(QuotaChangeParams p) {
        Previewed previewed = quotas.previewOf(p.clusterId(), request(p));
        KafkaEtags.require(p.etag(), previewed.view().etag());
        refuseIfInvalid(previewed);
        Map<String, Double> after = new TreeMap<>(previewed.now());
        previewed.change().limits().forEach((key, value) -> {
            if (value.isPresent()) {
                after.put(key, value.get());
            } else {
                after.remove(key);
            }
        });
        Map<String, Object> began = new LinkedHashMap<>();
        began.put("entity", previewed.entity().label());
        began.put("before", Map.of("limits", previewed.now()));
        began.put("after", Map.of("limits", after));
        began.put("affected", previewed.view().affectedCount());
        AuditEvent event = audit.begin(
                actors.resolve(),
                "CHANGE_CLIENT_QUOTA",
                "CLIENT_QUOTA",
                previewed.entity().label(),
                p.clusterId(),
                null,
                began,
                false);
        try {
            ClientQuota applied = quotas.change(
                    p.clusterId(),
                    q -> q.apply(previewed.entity(), previewed.change().limits(), Precondition.ifMatch(p.etag())));
            audit.finish(event, false, 1, null, Map.of("readBack", Map.of("limits", applied.limits())));
            offerWayBack(p, previewed);
            return KafkaQuotas.view(applied);
        } catch (IllegalArgumentException e) {
            // The broker refused the values at apply, though its validation passed at preview.
            KafkaProblemException refused = new KafkaProblemException(
                    KafkaProblems.INVALID_QUOTA, KafkaQuotas.refusal(previewed.change(), e.getMessage()), e);
            audit.fail(event, SecretRedactor.redact(refused.getMessage()));
            throw refused;
        } catch (ChangeInDoubtException e) {
            audit.inDoubt(event, e.getMessage());
            throw e;
        } catch (RuntimeException e) {
            audit.fail(event, SecretRedactor.redact(e.getMessage()));
            throw e;
        }
    }

    /** Each limit it changed goes back to what it was, and one that was not there is removed again. */
    private void offerWayBack(QuotaChangeParams p, Previewed previewed) {
        Map<String, Double> set = new TreeMap<>();
        List<String> remove = new ArrayList<>();
        for (String limit : previewed.change().limits().keySet()) {
            Double before = previewed.now().get(limit);
            if (before == null) {
                remove.add(limit);
            } else {
                set.put(limit, before);
            }
        }
        wayBack.offer("kafka.client-quota.change", new QuotaInput(p.clusterId(), p.entity(), set, remove), null);
    }

    private static void refuseIfInvalid(Previewed previewed) {
        if (!previewed.view().valid()) {
            throw new KafkaProblemException(
                    KafkaProblems.INVALID_QUOTA,
                    KafkaQuotas.refusal(
                            previewed.change(),
                            String.join(" ", previewed.view().errors())));
        }
    }

    private static QuotaChangeRequest request(QuotaChangeParams p) {
        return new QuotaChangeRequest(p.entity(), p.set(), p.remove(), p.etag());
    }
}
