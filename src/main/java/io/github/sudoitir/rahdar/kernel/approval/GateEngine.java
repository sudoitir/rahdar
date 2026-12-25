package io.github.sudoitir.rahdar.kernel.approval;

import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditScope;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.FailureText;
import io.github.sudoitir.rahdar.kernel.core.Ids;
import io.github.sudoitir.rahdar.kernel.core.SecretRedactor;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalProviderRegistry.AttachedProvider;
import io.github.sudoitir.rahdar.kernel.gate.ApprovalUnavailableException;
import io.github.sudoitir.rahdar.kernel.gate.AuthKind;
import io.github.sudoitir.rahdar.kernel.gate.BuiltInApprovalProvider;
import io.github.sudoitir.rahdar.kernel.gate.CanonicalJson;
import io.github.sudoitir.rahdar.kernel.gate.ChangedRows;
import io.github.sudoitir.rahdar.kernel.gate.DisplayRow;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.ExecutionMode;
import io.github.sudoitir.rahdar.kernel.gate.GateContext;
import io.github.sudoitir.rahdar.kernel.gate.GateDecision;
import io.github.sudoitir.rahdar.kernel.gate.GatePreview;
import io.github.sudoitir.rahdar.kernel.gate.GateRequest;
import io.github.sudoitir.rahdar.kernel.gate.GateScope;
import io.github.sudoitir.rahdar.kernel.gate.GateTicket;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperation;
import io.github.sudoitir.rahdar.kernel.gate.GatedOperationRegistry;
import io.github.sudoitir.rahdar.kernel.gate.HeldEvent;
import io.github.sudoitir.rahdar.kernel.gate.HeldState;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationDeniedException;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.gate.OperationScope;
import io.github.sudoitir.rahdar.kernel.gate.PolicyRef;
import io.github.sudoitir.rahdar.kernel.gate.Requester;
import io.github.sudoitir.rahdar.kernel.gate.Trait;
import io.github.sudoitir.rahdar.kernel.plugin.PluginScopedBeans;
import io.github.sudoitir.rahdar.kernel.security.ActorResolver;
import io.github.sudoitir.rahdar.kernel.security.RahdarPrincipal;
import io.github.sudoitir.rahdar.kernel.security.ScopeHierarchy;
import io.github.sudoitir.rahdar.kernel.security.TokenPrincipal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The one {@link OperationGate} (ADR-0179, design decision 4). In order: an issued replay ticket runs its approved
 * request once; an issued covering ticket runs the items of an operation the gate let through; with no provider armed
 * the action runs without being asked about; break-glass runs it and audits the bypass; a provider that is armed but not
 * attached here fails closed, and so does not being able to tell which one is armed ({@link
 * ApprovalProviderRegistry#armed()}). Otherwise the request is built as the requester sees it and the provider, bounded,
 * allows it (it runs, covered, with the policy on its audit row), denies it (refused and audited) or holds it (stored
 * with its seal, its audit row, its first event and the approvers' inbox items in one transaction). An emergency brake
 * runs without being asked about whatever is armed ({@link EmergencyBrakes}, ADR-0283). Whatever runs is
 * recorded as one operation, with or without a provider ({@link OperationRuns}, ADR-0281).
 */
@Component
@Slf4j
class GateEngine implements OperationGate, PluginScopedBeans {

    static final String PLUGIN_BEAN_NAME = "operationGate";

    static final String REDACTED = "[redacted]";
    static final int MAX_REASON = 500;
    static final String SUPERSEDED =
            "Another approval provider decides now, and this was requested again, so this request was cancelled.";
    static final String ALLOWED_SINCE =
            "This was requested again and no longer needed approval, so this request was cancelled.";
    static final String NO_APPROVER =
            "No other user may approve this, so it cannot be held. Grant the approver permission to"
                    + " a second person, or have whoever runs this deployment set the break-glass switch to recover"
                    + " (see the guide on approvals).";

    static final String NO_APPROVER_EVERYWHERE =
            "This acts on more than one cluster, and no other user may approve requests on all of them, so it cannot be"
                    + " held. Grant the approver permission on each of these clusters to a second person.";

    /** The keyed digest an audit row carries; rows of older releases hold the hash itself as "paramsHash". */
    private static final String REQUEST_DIGEST = "requestDigest";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GatedOperationRegistry operations;
    private final ApprovalProviderRegistry providers;
    private final IssuedTickets tickets;
    private final ProviderCalls calls;
    private final HeldStore store;
    private final Seals seals;
    private final RequestApprovers approvers;
    private final ApprovalNotices notices;
    private final GateBounds bounds;
    private final AuditService audit;
    private final ActorResolver actors;
    private final BreakGlass breakGlass;
    private final Executions executions;
    private final OperationRuns runs;
    private final ScopeHierarchy hierarchy;
    private final TransactionTemplate newTransaction;

    GateEngine(
            GatedOperationRegistry operations,
            ApprovalProviderRegistry providers,
            IssuedTickets tickets,
            ProviderCalls calls,
            HeldStore store,
            Seals seals,
            RequestApprovers approvers,
            ApprovalNotices notices,
            GateBounds bounds,
            AuditService audit,
            ActorResolver actors,
            BreakGlass breakGlass,
            Executions executions,
            OperationRuns runs,
            ScopeHierarchy hierarchy,
            PlatformTransactionManager transactions) {
        this.operations = operations;
        this.providers = providers;
        this.tickets = tickets;
        this.calls = calls;
        this.store = store;
        this.seals = seals;
        this.approvers = approvers;
        this.notices = notices;
        this.bounds = bounds;
        this.audit = audit;
        this.actors = actors;
        this.breakGlass = breakGlass;
        this.executions = executions;
        this.runs = runs;
        this.hierarchy = hierarchy;
        this.newTransaction = new TransactionTemplate(transactions);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Each plugin gets the gate for its own operation types only (ADR-0111). */
    @Override
    public Map<String, Object> beansFor(String pluginId) {
        return Map.of(PLUGIN_BEAN_NAME, new ScopedOperationGate(this, operations, pluginId));
    }

    @Override
    public <R> R run(Operation operation, Supplier<R> action) {
        GatedOperation<Record> type = typeOf(operation);
        Record params = operation.params();
        if (GateScope.COVERED.isBound() && tickets.issued(GateScope.COVERED.get())) {
            GateTicket ticket = GateScope.COVERED.get();
            return ticket.replay() ? replay(ticket, type, params, action) : action.get();
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("The approval gate was called inside a transaction for '" + type.type()
                    + "'. Call OperationGate.run outside any transaction: a hold commits on its own.");
        }
        if (EmergencyBrakes.covers(type)) {
            return covered(type, params, null, null, action);
        }
        if (breakGlass.active()) {
            return bypasses() ? bypass(type, params, action) : covered(type, params, null, null, action);
        }
        Optional<String> armed = providers.armedProviderId();
        if (armed.isEmpty()) {
            return covered(type, params, null, null, action);
        }
        AttachedProvider provider = attached(armed.get());
        Requester requester = currentRequester()
                .orElseThrow(() -> deny(type, null, "Only a signed-in user may run this while approvals are on."));
        Built built = build(type, params, requester);
        if (type.mode() == ExecutionMode.BY_REQUESTER) {
            Optional<HeldRow> approved = store.openDuplicate(requester.userId(), built.hash())
                    .filter(row -> row.state() == HeldState.APPROVED
                            && row.mode() == ExecutionMode.BY_REQUESTER
                            && row.providerId().equals(provider.id()));
            if (approved.isPresent()) {
                return executions.completeByRequester(approved.get(), requester, action);
            }
        }
        GateDecision decision = calls.call("decide", () -> decide(provider, built, GateRequest.Mode.SUBMIT));
        return switch (decision) {
            case GateDecision.Allow(var policy) -> {
                endOpenDuplicate(built);
                yield covered(type, params, built.effect(), approval(provider.id(), policy), action);
            }
            case GateDecision.Deny(var reason) -> throw deny(type, built, reason);
            case GateDecision.Hold hold -> throw hold(built, provider, hold);
        };
    }

    @Override
    public GatePreview preview(Operation operation) {
        GatedOperation<Record> type = typeOf(operation);
        Optional<String> armed =
                EmergencyBrakes.covers(type) || breakGlass.active() ? Optional.empty() : providers.armedProviderId();
        if (armed.isEmpty()) {
            return new GatePreview(GatePreview.Outcome.RUN, null, null, null);
        }
        AttachedProvider provider = attached(armed.get());
        Requester requester = currentRequester().orElse(null);
        if (requester == null) {
            return new GatePreview(
                    GatePreview.Outcome.DENY, null, null, "Only a signed-in user may run this while approvals are on.");
        }
        Built built = build(type, operation.params(), requester);
        GateDecision decision = calls.call("decide", () -> decide(provider, built, GateRequest.Mode.PREVIEW));
        return switch (decision) {
            case GateDecision.Allow(var policy) ->
                new GatePreview(GatePreview.Outcome.RUN, policy, built.effect(), null);
            case GateDecision.Deny(var reason) ->
                new GatePreview(GatePreview.Outcome.DENY, null, built.effect(), reason);
            case GateDecision.Hold hold
            when tooLarge(built).isPresent() ->
                new GatePreview(
                        GatePreview.Outcome.DENY,
                        hold.policy(),
                        built.effect(),
                        tooLarge(built).orElseThrow());
            case GateDecision.Hold hold ->
                approvers
                                .eligible(
                                        requester.userId(),
                                        RequestApprovers.clusters(provider, built.scope(), built.places()),
                                        provider,
                                        store.now())
                                .isEmpty()
                        ? new GatePreview(
                                GatePreview.Outcome.DENY,
                                hold.policy(),
                                built.effect(),
                                noApprover(RequestApprovers.clusters(provider, built.scope(), built.places())))
                        : new GatePreview(GatePreview.Outcome.HOLD, hold.policy(), built.effect(), null);
        };
    }

    // ---- steps ---------------------------------------------------------------------------------------

    /** Asks the provider. Only the built-in one is told of every place the request acts: a plugin's API has one scope. */
    private static GateDecision decide(AttachedProvider provider, Built built, GateRequest.Mode mode) {
        GateRequest request = built.request(mode);
        return provider.provider() instanceof BuiltInApprovalProvider builtIn
                ? builtIn.decide(request, built.places())
                : provider.provider().decide(request);
    }

    @SuppressWarnings("unchecked")
    private GatedOperation<Record> typeOf(Operation operation) {
        Class<? extends Record> paramsType = operation.params().getClass();
        return (GatedOperation<Record>) operations
                .forParams((Class<Record>) paramsType)
                .orElseThrow(() -> new IllegalStateException(
                        "No gated operation is registered for the parameters " + paramsType.getName()));
    }

    /** An issued replay ticket lets its approved request through once, and covers what it does. */
    private <R> R replay(GateTicket ticket, GatedOperation<Record> type, Record params, Supplier<R> action) {
        String hash = HexFormat.of()
                .formatHex(CanonicalJson.hash(type.type(), type.version(), CanonicalJson.writeAnySize(params)));
        if (!ticket.type().equals(type.type()) || !ticket.paramsHash().equals(hash)) {
            throw new ReplayMismatchException("The approved request's replay asked for a different operation ("
                    + type.type() + "), so nothing was run.");
        }
        if (!tickets.consume(ticket)) {
            throw new ReplayMismatchException("An approved request runs once; its replay reached the gate again.");
        }
        // Whoever runs the approved request records it: a replay need not come through here.
        GateTicket cover = tickets.covering(type.type(), ticket.operationId());
        try {
            return ScopedValue.where(GateScope.COVERED, cover).call(action::get);
        } finally {
            tickets.release(cover);
        }
    }

    /**
     * Runs the action as one recorded operation, whose items pass the gate without being asked about or recorded.
     *
     * @param effect what it was estimated to do, or null when nobody had to decide
     * @param approval what let it through, or null while approvals are off
     */
    private <R> R covered(
            GatedOperation<Record> type,
            Record params,
            Effect effect,
            Map<String, String> approval,
            Supplier<R> action) {
        UUID operation =
                runs.start(type, params, effect, currentRequester().orElse(null), currentTokenName(), approval);
        OperationHeader.set(operation);
        GateTicket ticket = tickets.covering(type.type(), operation);
        try {
            ScopedValue.Carrier scope = ScopedValue.where(GateScope.COVERED, ticket);
            R result = (approval == null ? scope : scope.where(AuditScope.APPROVAL, approval)).call(action::get);
            runs.returned(operation);
            return result;
        } catch (RuntimeException | Error e) {
            runs.failed(operation, e);
            throw e;
        } finally {
            tickets.release(ticket);
        }
    }

    /** Whether break-glass passes a provider by. One that cannot say whether it is armed is what break-glass is for. */
    private boolean bypasses() {
        try {
            return providers.armed().isPresent();
        } catch (ApprovalUnavailableException _) {
            return true;
        }
    }

    private <R> R bypass(GatedOperation<Record> type, Record params, Supplier<R> action) {
        String hash = HexFormat.of()
                .formatHex(CanonicalJson.hash(type.type(), type.version(), CanonicalJson.writeAnySize(params)));
        UUID clusterId = null;
        String summary = type.type();
        try {
            clusterId = type.scope(params).clusterId();
            summary = type.summary(params);
        } catch (RuntimeException e) {
            log.warn("approval-gate break-glass could not describe {}: {}", type.type(), e.toString());
        }
        AuditEvent event = audit.begin(
                actors.resolve(),
                "GATE_BYPASSED",
                "GATED_OPERATION",
                summary,
                clusterId,
                null,
                Map.of("type", type.type(), REQUEST_DIGEST, digestOrNone(hash), "breakGlass", breakGlass.reason()),
                false);
        audit.succeed(event, 1);
        log.warn("approval-gate bypassed type={} reason=\"break-glass\"", type.type());
        return covered(type, params, null, Map.of("bypass", "break-glass"), action);
    }

    /** Break-glass is the way out, so it does not stop because this replica lacks the key a digest needs. */
    private String digestOrNone(String hash) {
        try {
            return seals.shownHash(currentUserId(), hash);
        } catch (IllegalStateException e) {
            log.warn("approval-gate break-glass recorded without a request digest: {}", e.getMessage());
            return "unavailable";
        }
    }

    private AttachedProvider attached(String providerId) {
        return providers
                .attached(providerId)
                .orElseThrow(() -> new ApprovalUnavailableException("The approval provider '" + providerId
                        + "' is installed but not running on this Rahdar instance, so nothing was run. Try again"
                        + " once it is running."));
    }

    /**
     * The request as the provider sees it, built on the requester's thread: every estimate is theirs.
     *
     * @param hashHex the hash the request is stored and sealed under
     * @param shownHash what stands for it everywhere else ({@link Seals#shownHash})
     * @param places {@code scope} first, then wherever else the request acts
     */
    record Built(
            GatedOperation<Record> type,
            String canonical,
            String hashHex,
            String shownHash,
            String redacted,
            Set<Trait> traits,
            OperationScope scope,
            Collection<OperationScope> places,
            String summary,
            List<DisplayRow> display,
            Effect effect,
            Effect shownEffect,
            Requester requester) {

        byte[] hash() {
            return HexFormat.of().parseHex(hashHex);
        }

        GateRequest request(GateRequest.Mode mode) {
            return new GateRequest(
                    mode,
                    type.type(),
                    type.version(),
                    traits,
                    type.mode(),
                    scope,
                    summary,
                    display,
                    redacted,
                    shownHash,
                    shownEffect,
                    requester);
        }
    }

    private Built build(GatedOperation<Record> type, Record params, Requester requester) {
        String canonical = CanonicalJson.writeAnySize(params);
        String hashHex = HexFormat.of().formatHex(CanonicalJson.hash(type.type(), type.version(), canonical));
        Effect effect;
        try {
            effect = type.estimate(params);
        } catch (ApprovalUnavailableException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("approval-gate estimate type={} failed", type.type(), e);
            throw new ApprovalUnavailableException(
                    "Rahdar could not estimate what this would do, so it was not run: " + FailureText.of(e), e);
        }
        if (effect == null) {
            throw new ApprovalUnavailableException("Rahdar could not estimate what this would do, so it was not run.");
        }
        OperationScope declared = type.scope(params);
        OperationScope scope = declared == null ? OperationScope.GLOBAL : declared;
        Collection<OperationScope> places = new LinkedHashSet<>(List.of(scope));
        places.addAll(type.alsoActsOn(params));
        return new Built(
                type,
                canonical,
                hashHex,
                seals.shownHash(requester.userId(), hashHex),
                redact(canonical, type.redactedPaths()),
                Set.copyOf(type.traits(params)),
                scope,
                places,
                SecretRedactor.redact(type.summary(params)),
                type.display(params).stream().map(GateEngine::readable).toList(),
                readable(effect),
                seals.shown(requester.userId(), readable(effect)),
                requester);
    }

    private OperationHeldException hold(Built built, AttachedProvider provider, GateDecision.Hold hold) {
        if (hold.ttl().compareTo(ApprovalSettings.MIN_HOLD) < 0) {
            log.warn(
                    "approval-gate provider={} asked to hold for {}, under Rahdar's minimum",
                    provider.id(),
                    hold.ttl());
            throw new ApprovalUnavailableException("The approval provider asked to hold this for " + hold.ttl()
                    + ", under the 1 minute Rahdar allows; nothing was run.");
        }
        Duration maxHold = bounds.maxHold();
        Duration ttl = hold.ttl().compareTo(maxHold) > 0 ? maxHold : hold.ttl();
        if (!ttl.equals(hold.ttl())) {
            log.info(
                    "approval-gate provider={} asked to hold for {}, held for {}, Rahdar's maximum",
                    provider.id(),
                    hold.ttl(),
                    ttl);
        }
        requireHoldable(built);
        Requester requester = built.requester();
        Optional<HeldRow> existing = store.openDuplicate(requester.userId(), built.hash());
        if (existing.isPresent() && !superseded(existing.get(), provider)) {
            return held(existing.get());
        }
        Instant now = store.now();
        List<UUID> clusters = RequestApprovers.clusters(provider, built.scope(), built.places());
        List<UUID> asked = approvers.eligible(requester.userId(), clusters, provider, now);
        if (asked.isEmpty()) {
            throw deny(built.type(), built, noApprover(clusters));
        }
        // The one this replaces is about to end.
        int open = store.openCount(requester.userId()) - (existing.isPresent() ? 1 : 0);
        if (open >= bounds.maxOpenPerRequester()) {
            throw new TooManyHeldOperationsException(open);
        }
        UUID id = Ids.v7();
        String type = built.type().type();
        byte[] sealed = seals.sealPayload(
                id,
                type,
                new Seals.Payload(
                        built.canonical(),
                        built.hashHex(),
                        requester.userId(),
                        requester.authKind(),
                        requester.tokenId(),
                        Seals.policyDigest(hold.policy()),
                        built.effect().etag()));
        Map<String, Object> auditParams = new LinkedHashMap<>();
        auditParams.put("heldOperation", id.toString());
        auditParams.put("type", type);
        auditParams.put("provider", provider.id());
        auditParams.put("policy", policyLabel(hold.policy()));
        auditParams.put(REQUEST_DIGEST, built.shownHash());
        AuditEvent event = audit.begin(
                actors.resolve(),
                "OPERATION_HELD",
                "HELD_OPERATION",
                built.summary(),
                built.scope().clusterId(),
                null,
                auditParams,
                false);
        HeldRow row;
        try {
            row = newTransaction.execute(status -> {
                existing.ifPresent(waiting -> cancel(waiting, SUPERSEDED));
                boolean inserted = store.insert(new HeldStore.NewHeld(
                        id,
                        type,
                        built.type().version(),
                        built.type().mode(),
                        requester.authKind(),
                        provider.id(),
                        requester.userId(),
                        requester.username(),
                        requester.tokenId(),
                        currentTokenName(),
                        built.summary(),
                        hold.approverHint(),
                        built.traits(),
                        built.redacted(),
                        built.display(),
                        built.effect(),
                        hold.policy(),
                        built.hash(),
                        sealed,
                        built.scope().clusterId(),
                        built.scope().environmentId(),
                        otherClusters(built),
                        ttl,
                        event.getId()));
                if (!inserted) {
                    return null;
                }
                HeldRow stored = store.get(id).orElseThrow();
                store.event(id, HeldEvent.Kind.REQUESTED, requester.userId(), requester.username(), null);
                notices.held(stored, asked, alsoOn(clusters), now);
                return stored;
            });
        } catch (RuntimeException e) {
            audit.fail(event, FailureText.of(e));
            throw e;
        }
        if (row == null) {
            HeldRow first =
                    store.openDuplicate(requester.userId(), built.hash()).orElseThrow();
            audit.refuse(event, "The same request is already open as " + first.id());
            return held(first);
        }
        audit.succeed(event, 1);
        log.info(
                "approval-gate held id={} type={} provider={} requester={}",
                id,
                type,
                provider.id(),
                requester.username());
        return held(row);
    }

    /**
     * The clusters it acts on besides its own, for telling people about it. Not known when it also acts on the whole
     * installation, which no list of clusters says.
     */
    private static List<UUID> otherClusters(Built built) {
        List<UUID> others = built.places().stream()
                .map(OperationScope::clusterId)
                .filter(cluster -> !Objects.equals(cluster, built.scope().clusterId()))
                .distinct()
                .toList();
        return others.stream().anyMatch(Objects::isNull) ? null : others;
    }

    private static String noApprover(List<UUID> clusters) {
        return clusters.size() > 1 ? NO_APPROVER_EVERYWHERE : NO_APPROVER;
    }

    /** The names of the clusters after the request's own. Whoever is told them may approve on each. */
    private List<String> alsoOn(List<UUID> clusters) {
        return clusters.stream()
                .skip(1)
                .filter(Objects::nonNull)
                .map(hierarchy::clusterName)
                .filter(Objects::nonNull)
                .toList();
    }

    /**
     * Whether an open request waits for a provider that no longer decides. Nobody can decide it, and it would stand in
     * the way of asking the one that does.
     */
    private static boolean superseded(HeldRow open, AttachedProvider provider) {
        return open.state() != HeldState.EXECUTING && !open.providerId().equals(provider.id());
    }

    /** Cancels the request in the caller's transaction; false when it already runs or ended. */
    private boolean cancel(HeldRow open, String why) {
        Optional<HeldRow> ended =
                store.end(open.id(), List.of(HeldState.HELD, HeldState.APPROVED), HeldState.CANCELLED, why);
        ended.ifPresent(row -> {
            store.event(row.id(), HeldEvent.Kind.CANCELLED, null, null, why);
            notices.ended(row);
        });
        return ended.isPresent();
    }

    /**
     * Before the action runs because the provider allows it: ends the requester's open request for the same change, which
     * this provider or another one held earlier and which would repeat it once approved. When that request can no longer
     * be cancelled, because it already runs or has just ended, this one is answered with it and does not run.
     */
    private void endOpenDuplicate(Built built) {
        Optional<HeldRow> open = store.openDuplicate(built.requester().userId(), built.hash());
        if (open.isPresent()
                && !Boolean.TRUE.equals(newTransaction.execute(status -> cancel(open.get(), ALLOWED_SINCE)))) {
            throw held(open.get());
        }
    }

    private static OperationHeldException held(HeldRow row) {
        return new OperationHeldException(row.id(), row.summary(), row.expiresAt());
    }

    private OperationDeniedException deny(GatedOperation<Record> type, Built built, String reason) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("type", type.type());
        if (built != null) {
            params.put(REQUEST_DIGEST, built.shownHash());
        }
        audit.refused(
                actors.resolve(),
                "OPERATION_DENIED",
                "GATED_OPERATION",
                built == null ? type.type() : built.summary(),
                built == null ? null : built.scope().clusterId(),
                params,
                reason);
        return new OperationDeniedException(reason);
    }

    /**
     * Why the request cannot be held, when what is kept of it to be read is too large. Only a hold is stored and shown
     * to an approver, so a request that runs at once has no such bound; and what is redacted does not count, because
     * nobody reads it.
     */
    private static Optional<String> tooLarge(Built built) {
        int bytes = built.redacted().getBytes(StandardCharsets.UTF_8).length;
        return bytes <= CanonicalJson.MAX_BYTES
                ? Optional.empty()
                : Optional.of(
                        "This needs approval, and it is too large to be held: what an approver would read of it is "
                                + bytes + " bytes, more than the " + CanonicalJson.MAX_BYTES
                                + " allowed. Ask for less at once.");
    }

    private static void requireHoldable(Built built) {
        tooLarge(built).ifPresent(why -> {
            throw new IllegalArgumentException(why);
        });
    }

    // ---- helpers -------------------------------------------------------------------------------------

    /** What the audit rows of an operation the gate let through carry about it. */
    static Map<String, String> approval(String providerId, PolicyRef policy) {
        return Map.of("provider", providerId, "policy", policyLabel(policy));
    }

    static String policyLabel(PolicyRef policy) {
        return policy.id() + "@" + policy.version();
    }

    /**
     * The signed-in user behind this thread, and how they came in: an API token, or an MCP agent when the entry
     * point bound {@link GateContext#ORIGIN} so; otherwise a session. Empty without an account.
     */
    static Optional<Requester> currentRequester() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof RahdarPrincipal principal) || principal.userId() == null) {
            return Optional.empty();
        }
        UUID tokenId = principal instanceof TokenPrincipal token ? token.tokenId() : null;
        boolean agent = GateContext.ORIGIN.isBound() && GateContext.ORIGIN.get() == AuthKind.AGENT;
        AuthKind kind = AuthKind.SESSION;
        if (agent) {
            kind = AuthKind.AGENT;
        } else if (tokenId != null) {
            kind = AuthKind.TOKEN;
        }
        return Optional.of(new Requester(principal.userId(), principal.getUsername(), kind, tokenId));
    }

    static UUID currentUserId() {
        return currentRequester().map(Requester::userId).orElse(null);
    }

    /** The name of the API token the signed-in user came in with, or {@code null} for a session. */
    private static String currentTokenName() {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof RahdarPrincipal principal ? principal.tokenName() : null;
    }

    /** The row without the credentials its operation left in it. A secret that changes still reads as a change. */
    static DisplayRow readable(DisplayRow row) {
        return ChangedRows.said(row, SecretRedactor::redact);
    }

    /** The effect with its sentence free of credentials; the count and the key it is checked by stay. */
    static Effect readable(Effect effect) {
        return new Effect(
                effect.count(),
                effect.unit(),
                effect.etag(),
                SecretRedactor.redact(effect.detail()),
                effect.countUnknown());
    }

    /**
     * The canonical parameters as others may read them: each of {@code paths} (JSON Pointers) replaced by
     * {@value #REDACTED}, and what looks like a credential masked in every other text. What runs is the sealed copy.
     */
    static String redact(String canonical, Set<String> paths) {
        JsonNode tree = withoutCredentials(JSON.readTree(canonical));
        for (String path : paths == null ? Set.<String>of() : paths) {
            if (path == null || !path.startsWith("/")) {
                continue;
            }
            String[] tokens = path.substring(1).split("/", -1);
            JsonNode parent = tree;
            for (int i = 0; i < tokens.length - 1 && parent != null; i++) {
                parent = child(parent, unescape(tokens[i]));
            }
            String last = unescape(tokens[tokens.length - 1]);
            if (parent instanceof ObjectNode object && object.has(last)) {
                object.put(last, REDACTED);
            } else if (parent instanceof ArrayNode array
                    && last.matches("\\d+")
                    && Integer.parseInt(last) < array.size()) {
                array.set(Integer.parseInt(last), JSON.getNodeFactory().textNode(REDACTED));
            }
        }
        return CanonicalJson.writeAnySize(tree);
    }

    private static JsonNode withoutCredentials(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.propertyNames().forEach(name -> object.set(name, withoutCredentials(object.get(name))));
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                array.set(i, withoutCredentials(array.get(i)));
            }
        } else if (node.isString()) {
            return JSON.getNodeFactory().textNode(SecretRedactor.redact(node.stringValue()));
        }
        return node;
    }

    private static JsonNode child(JsonNode node, String token) {
        if (node.isObject()) {
            return node.get(token);
        }
        if (node.isArray() && token.matches("\\d+")) {
            return node.get(Integer.parseInt(token));
        }
        return null;
    }

    private static String unescape(String token) {
        return token.replace("~1", "/").replace("~0", "~");
    }
}
