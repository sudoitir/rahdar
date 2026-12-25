package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.approval.policy.ApprovalPolicies.PolicyDeleteParams;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.core.StalePreviewException;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.GatePreview;
import io.github.sudoitir.rahdar.kernel.gate.GateScope;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperation;
import io.github.sudoitir.rahdar.kernel.gate.PublishedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Previews and runs an operation by its type (ADR-0282): the same steps for every type, so a change is asked for the
 * same way whatever it changes. The input is resolved, which authorises it, then the effect is estimated and pinned in
 * one key; running does both again and refuses a key that no longer matches. It then passes the gate like any other
 * request, and is held, recorded and audited the same.
 */
@Slf4j
@Service
public class OperationTypes {

    /** A type that can be run this way, and what it takes. */
    public record Published(String type, String description, boolean reversible, Map<String, Object> input) {}

    /**
     * What running it now would do.
     *
     * @param decision whether it would run, be held or be denied, and by which policy
     * @param etag pins the request and the state of what it acts on, though not how many messages a busy queue holds;
     *     running needs it
     * @param cancelsRequests how many open requests it cancels because it deletes the last approval policy; null for
     *     every other change. It is not pinned: requests come and go while somebody reads
     */
    public record Plan(
            String type,
            int version,
            String summary,
            List<DisplayRow> display,
            Set<Trait> traits,
            Effect effect,
            boolean reversible,
            GatePreview decision,
            String etag,
            Integer cancelsRequests) {}

    private record Resolved(GatedOperation<Record> operation, Record params, Effect effect, String etag) {}

    private final PublishedOperationRegistry published;
    private final GatedOperationRegistry operations;
    private final OperationGate gate;
    private final Operations records;
    private final HeldMaintenance requests;
    private final Seals seals;

    OperationTypes(
            PublishedOperationRegistry published,
            GatedOperationRegistry operations,
            OperationGate gate,
            Operations records,
            HeldMaintenance requests,
            Seals seals) {
        this.published = published;
        this.operations = operations;
        this.gate = gate;
        this.records = records;
        this.requests = requests;
        this.seals = seals;
    }

    public List<Published> list() {
        return published.all().entrySet().stream()
                .map(entry -> new Published(
                        entry.getKey(),
                        entry.getValue().description(),
                        entry.getValue().reversible(),
                        OperationInputs.schema(entry.getValue().inputType())))
                .toList();
    }

    public Plan preview(String type, Map<String, Object> input) {
        Resolved resolved = resolve(type, input);
        GatedOperation<Record> operation = resolved.operation();
        Record params = resolved.params();
        return new Plan(
                operation.type(),
                operation.version(),
                SecretRedactor.redact(operation.summary(params)),
                operation.display(params).stream().map(GateEngine::readable).toList(),
                Set.copyOf(operation.traits(params)),
                seals.shown(GateEngine.currentUserId(), GateEngine.readable(resolved.effect())),
                publishedAs(type).reversible(),
                gate.preview(Operation.of(params)),
                resolved.etag(),
                params instanceof PolicyDeleteParams deletion && deletion.last() ? requests.openBuiltIn() : null);
    }

    /** Runs it if {@code etag} is what a preview answers now, and returns its record. */
    public Operations.Detail run(String type, Map<String, Object> input, String etag) {
        return run(type, input, etag, null);
    }

    /**
     * Runs it if {@code etag} is what a preview answers now, and returns its record.
     *
     * @param atMost refuses when it would now touch more than this, since the etag does not pin how much a busy queue
     *     holds, or when that is not known; null for no such limit. It is read just before the change, so what arrives in
     *     between still counts in. A run that is held for approval is bounded by its policy from there on.
     */
    public Operations.Detail run(String type, Map<String, Object> input, String etag, Long atMost) {
        if (etag == null || etag.isBlank()) {
            throw new IllegalArgumentException("Preview first, then send the preview's etag.");
        }
        Resolved resolved = resolve(type, input);
        if (!etag.equals(resolved.etag())) {
            throw new StalePreviewException(
                    "What this acts on changed since the preview, so nothing was changed. Preview again.");
        }
        if (atMost != null && resolved.effect().countUnknown()) {
            throw new StalePreviewException("How many " + resolved.effect().unit() + " it would change is not known, so"
                    + " it cannot be held to " + atMost
                    + " and nothing was changed. Leave atMost out to run it anyway.");
        }
        if (atMost != null && resolved.effect().count() > atMost) {
            throw new StalePreviewException("It would now change "
                    + resolved.effect().count() + " "
                    + resolved.effect().unit() + ", more than the " + atMost + " allowed, so nothing was changed."
                    + " Preview again.");
        }
        try {
            UUID id = gate.run(Operation.of(resolved.params()), () -> {
                resolved.operation().replay(resolved.params());
                return GateScope.COVERED.get().operationId();
            });
            return records.get(id);
        } catch (OperationHeldException e) {
            try {
                publishedAs(type).held(resolved.params(), e.expiresAt());
            } catch (RuntimeException failed) {
                // The request is held either way, and its id must reach whoever asked.
                log.warn("operation type={} held, but keeping what it will need failed", type, failed);
            }
            throw e;
        }
    }

    private Resolved resolve(String type, Map<String, Object> input) {
        PublishedOperation<Record, Record> entry = publishedAs(type);
        GatedOperation<Record> operation = operations
                .forParams(entry.paramsType())
                .orElseThrow(() -> new NotFoundException("Operation type", type));
        Record params = entry.resolve(OperationInputs.read(input, entry.inputType()));
        Effect effect = operation.estimate(params);
        return new Resolved(operation, params, effect, etag(operation, params, effect));
    }

    @SuppressWarnings("unchecked")
    private PublishedOperation<Record, Record> publishedAs(String type) {
        return (PublishedOperation<Record, Record>)
                published.forType(type).orElseThrow(() -> new NotFoundException("Operation type", type));
    }

    /**
     * Over the parameters too: they carry what the feature worked out, such as the groups that read a topic. Some of
     * that is a hash over a stored password, so the key that leaves is a keyed digest, which nobody can try guesses
     * against, and one user's does not run another's request.
     */
    private String etag(GatedOperation<Record> operation, Record params, Effect effect) {
        String pinned = CanonicalJson.writeAnySize(params) + '\n' + effect.etag();
        String hash = HexFormat.of().formatHex(CanonicalJson.hash(operation.type(), operation.version(), pinned));
        try {
            return seals.shownHash(GateEngine.currentUserId(), hash);
        } catch (IllegalStateException e) {
            log.warn("operation type={} not previewed or run: {}", operation.type(), e.getMessage());
            throw new ApprovalUnavailableException("This Rahdar instance cannot use its encryption key, so it cannot"
                    + " check a preview and nothing was run. Its log says why.");
        }
    }
}
