package io.github.sudoitir.rahdar.system.kafka;

import io.github.sudoitir.openbroker.ClusterConnection;
import io.github.sudoitir.openbroker.model.Attributes;
import io.github.sudoitir.openbroker.model.Scope;
import io.github.sudoitir.openbroker.operation.Operation.Create;
import io.github.sudoitir.openbroker.operation.Operation.Delete;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.platform.broker.BrokerGateway;
import io.github.sudoitir.rahdar.platform.broker.ChangeInDoubtException;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.Acl;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclBindingResult;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclChangeRequest;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclPreview;
import io.github.sudoitir.rahdar.system.kafka.web.KafkaViews.AclResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Adds and removes ACLs (ADR-0216): after a preview, held for approval where a policy says so, and audited. */
@Service
@RequiredArgsConstructor
public class KafkaAclChanges {

    /** The parameters of {@code access-rule.change}; the etag pins the ACLs the operator saw. */
    public record AclChangeParams(UUID clusterId, List<Acl> add, List<Acl> remove, String etag) {}

    static final String ADD = "add";
    static final String REMOVE = "remove";
    /** The most sentences about what a change does that a request carries. */
    static final int MAX_SENTENCES = 100;

    static final String APPLIED = "applied";
    static final String PARTIAL = "partial";
    static final String FAILED = "failed";
    static final String UNKNOWN = "unknown";
    static final String NOT_ATTEMPTED = "not-attempted";

    /** An ACL change that stopped part way; what was applied stays applied. */
    public static class AclPartialException extends KafkaProblemException {

        AclPartialException(AclResult result) {
            super(
                    KafkaProblems.KAFKA_ACL_PARTIAL,
                    "Only part of the ACL change was applied: " + result.added() + " added and " + result.removed()
                            + " removed before it stopped. "
                            + result.bindings().stream()
                                    .filter(b -> !APPLIED.equals(b.outcome()))
                                    .map(b -> b.action() + " " + b.acl().principal() + " "
                                            + b.acl().operation() + " on "
                                            + b.acl().resourceType() + " "
                                            + b.acl().name() + ": " + b.outcome()
                                            + (b.cause() == null ? "" : " (" + b.cause() + ")"))
                                    .reduce((a, b) -> a + "; " + b)
                                    .orElse(""));
        }
    }

    private final KafkaAcls acls;
    private final BrokerGateway gateway;
    private final OperationGate gate;
    private final AuditService audit;
    private final ActorResolver actors;

    public AclResult apply(UUID clusterId, AclChangeRequest request) {
        AclChangeParams resolved = resolve(clusterId, request);
        KafkaEtags.require(request.etag(), resolved.etag());
        return gated(resolved);
    }

    /** The change as the gate judges it, with the state of the ACLs it was read against. */
    AclChangeParams resolve(UUID clusterId, AclChangeRequest request) {
        AclPreview preview = acls.preview(clusterId, request);
        List<Acl> add = KafkaAcls.normalised(request.add());
        List<Acl> remove = KafkaAcls.normalised(request.remove());
        if (add.isEmpty() && remove.isEmpty()) {
            throw new IllegalArgumentException("Name at least one ACL to add or remove.");
        }
        return new AclChangeParams(clusterId, add, remove, preview.etag());
    }

    public Effect estimate(AclChangeParams p) {
        AclPreview preview = acls.preview(p.clusterId(), request(p));
        List<String> detail = new ArrayList<>();
        preview.losses().forEach(loss -> detail.add(loss + "."));
        detail.addAll(preview.notes());
        return new Effect((long) preview.added() + preview.removed(), "ACLs", preview.etag(), told(detail));
    }

    /** A wide rule can touch hundreds of principals, and the request stores this text. What is left out is said. */
    private static String told(List<String> sentences) {
        if (sentences.size() <= MAX_SENTENCES) {
            return String.join(" ", sentences);
        }
        return String.join(" ", sentences.subList(0, MAX_SENTENCES)) + " And " + (sentences.size() - MAX_SENTENCES)
                + " more effects that are not listed here.";
    }

    /** Run by its type, or released after approval: applying only in part is a failure whose message says which. */
    public void replay(AclChangeParams p) {
        AclResult result = run(p);
        if (PARTIAL.equals(result.outcome())) {
            throw new AclPartialException(result);
        }
    }

    @Gated("access-rule.change")
    private AclResult gated(AclChangeParams p) {
        return gate.run(Operation.of(p), () -> run(p));
    }

    private AclResult run(AclChangeParams p) {
        AclPreview preview = acls.preview(p.clusterId(), request(p));
        KafkaEtags.require(p.etag(), preview.etag());
        AuditEvent event = audit.begin(
                actors.resolve(),
                "CHANGE_ACLS",
                "ACCESS_RULE",
                "acls",
                p.clusterId(),
                null,
                Map.of("add", p.add(), "remove", p.remove(), "access", preview.access()),
                false);
        List<Acl> added = new ArrayList<>();
        List<Acl> removed = new ArrayList<>();
        List<AclBindingResult> bindings = new ArrayList<>();
        RuntimeException failure = null;
        try {
            ClusterConnection connection = gateway.cluster(p.clusterId());
            // Rules are added before others are removed, so a replacement never leaves a gap in access. The first
            // failure stops the run: what was applied stays applied and the rest is reported as not attempted.
            for (Acl a : p.add()) {
                failure = attempt(
                        failure,
                        bindings,
                        a,
                        ADD,
                        added,
                        () -> connection
                                .operations()
                                .execute(KafkaAcls.id(a), new Create(Attributes.empty()), Scope.whole())
                                .orThrow());
            }
            for (Acl a : p.remove()) {
                failure = attempt(
                        failure,
                        bindings,
                        a,
                        REMOVE,
                        removed,
                        () -> connection
                                .operations()
                                .execute(KafkaAcls.id(a), new Delete(false, false), Scope.whole())
                                .orThrow());
            }
        } catch (RuntimeException e) {
            failure = e;
        }
        if (failure != null) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("added", added);
            detail.put("removed", removed);
            List<Acl> unconfirmed = bindings.stream()
                    .filter(b -> UNKNOWN.equals(b.outcome()))
                    .map(AclBindingResult::acl)
                    .toList();
            detail.put("notAdded", without(without(p.add(), added), unconfirmed));
            detail.put("notRemoved", without(without(p.remove(), removed), unconfirmed));
            detail.put("unconfirmed", unconfirmed);
            detail.put("bindings", bindings);
            long done = (long) added.size() + removed.size();
            if (failure instanceof ChangeInDoubtException) {
                audit.inDoubt(event, done, failure.getMessage(), detail);
            } else {
                audit.finish(event, true, done, SecretRedactor.redact(failure.getMessage()), detail);
            }
            if (added.isEmpty() && removed.isEmpty()) {
                throw failure;
            }
            return new AclResult(added.size(), removed.size(), PARTIAL, List.copyOf(bindings));
        }
        // The cluster is asked again for what it holds, so the row records the state and not only the calls made.
        List<Acl> now;
        try {
            now = acls.held(p.clusterId(), concat(p.add(), p.remove())).acls();
        } catch (RuntimeException e) {
            audit.finish(
                    event,
                    true,
                    (long) added.size() + removed.size(),
                    "The ACLs were changed but the cluster could not be asked what it holds: "
                            + SecretRedactor.redact(e.getMessage()),
                    Map.of("added", added, "removed", removed));
            throw e;
        }
        List<Acl> missing = p.add().stream().filter(a -> !now.contains(a)).toList();
        List<Acl> remaining = p.remove().stream().filter(now::contains).toList();
        boolean confirmed = missing.isEmpty() && remaining.isEmpty();
        audit.finish(
                event,
                !confirmed,
                (long) preview.added() + preview.removed(),
                confirmed ? null : "The cluster does not hold the ACLs as changed.",
                Map.of("access", preview.access(), "aclsRead", now.size(), "missing", missing, "remaining", remaining));
        return new AclResult(preview.added(), preview.removed(), APPLIED, List.copyOf(bindings));
    }

    /**
     * One binding: skipped once an earlier one failed, otherwise run, and recorded as applied, failed or, when
     * the cluster did not confirm it, unknown, with the broker's words. Returns the first failure, if any, so the caller stops asking the cluster for more.
     */
    private static RuntimeException attempt(
            RuntimeException earlier,
            List<AclBindingResult> bindings,
            Acl acl,
            String action,
            List<Acl> done,
            Runnable call) {
        if (earlier != null) {
            bindings.add(new AclBindingResult(acl, action, NOT_ATTEMPTED, null));
            return earlier;
        }
        try {
            KafkaFailures.change(() -> {
                call.run();
                return null;
            });
            done.add(acl);
            bindings.add(new AclBindingResult(acl, action, APPLIED, null));
            return null;
        } catch (RuntimeException e) {
            String outcome = e instanceof ChangeInDoubtException ? UNKNOWN : FAILED;
            bindings.add(
                    new AclBindingResult(acl, action, outcome, SecretRedactor.redact(String.valueOf(e.getMessage()))));
            return e;
        }
    }

    private static List<Acl> concat(List<Acl> a, List<Acl> b) {
        List<Acl> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }

    private static List<Acl> without(List<Acl> all, List<Acl> done) {
        return all.stream().filter(a -> !done.contains(a)).toList();
    }

    private static AclChangeRequest request(AclChangeParams p) {
        return new AclChangeRequest(p.add(), p.remove(), p.etag());
    }
}
