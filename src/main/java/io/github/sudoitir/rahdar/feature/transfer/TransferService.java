package io.github.sudoitir.rahdar.feature.transfer;

import io.github.sudoitir.rahdar.feature.messages.MessagePermissions;
import io.github.sudoitir.rahdar.feature.resources.ResourcePermissions;
import io.github.sudoitir.rahdar.feature.transfer.TransferRunMapper.Derived;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunEntity;
import io.github.sudoitir.rahdar.feature.transfer.internal.persistence.TransferRunRepository;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferPreviewRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.LogTransferViews.LogTransferRunView;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferRun;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.Finding;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.FindingKind;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.OrphanReturnRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.OrphanReturnView;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.OrphanView;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.SelectionKind;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferEnd;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferExecuteRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferPreviewRequest;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferRunView;
import io.github.sudoitir.rahdar.feature.transfer.web.TransferViews.TransferSelection;
import io.github.sudoitir.rahdar.kernel.audit.AuditEvent;
import io.github.sudoitir.rahdar.kernel.audit.AuditScope;
import io.github.sudoitir.rahdar.kernel.audit.AuditService;
import io.github.sudoitir.rahdar.kernel.core.ConflictException;
import io.github.sudoitir.rahdar.kernel.core.CoreProblems;
import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.gate.Effect;
import io.github.sudoitir.rahdar.kernel.gate.Gated;
import io.github.sudoitir.rahdar.kernel.gate.Operation;
import io.github.sudoitir.rahdar.kernel.gate.OperationGate;
import io.github.sudoitir.rahdar.kernel.gate.OperationHeldException;
import io.github.sudoitir.rahdar.kernel.plugin.ResourceType;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaRegistry;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard;
import io.github.sudoitir.rahdar.kernel.security.ClusterAccessGuard.Requirement;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff;
import io.github.sudoitir.rahdar.kernel.security.OperatorHandoff.Operator;
import io.github.sudoitir.rahdar.kernel.security.PermissionResolver;
import io.github.sudoitir.rahdar.kernel.security.Permissions;
import io.github.sudoitir.rahdar.kernel.security.ResourceIdTexts;
import io.github.sudoitir.rahdar.kernel.security.ResourceRef;
import io.github.sudoitir.rahdar.kernel.settings.SettingsService;
import io.github.sudoitir.rahdar.platform.broker.BrokerConnectionException;
import io.github.sudoitir.rahdar.platform.broker.BrokerProblems;
import io.github.sudoitir.rahdar.platform.broker.BrokerSettings;
import io.github.sudoitir.rahdar.platform.broker.BrokerXmlSnippets;
import io.github.sudoitir.rahdar.platform.broker.BulkCapExceededException;
import io.github.sudoitir.rahdar.platform.broker.RahdarNames;
import io.github.sudoitir.rahdar.platform.broker.ResourceIds;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance.AcceptanceFacts;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance.AcceptanceFinding;
import io.github.sudoitir.rahdar.platform.broker.TransferAcceptance.AcceptanceInput;
import io.github.sudoitir.rahdar.platform.broker.TransferStaging;
import io.github.sudoitir.rahdar.platform.broker.TransferStaging.TransferSource;
import io.github.sudoitir.rahdar.platform.clusters.ClusterDirectory;
import io.github.sudoitir.rahdar.platform.clusters.ClusterNode;
import io.github.sudoitir.rahdar.platform.clusters.CreationRules;
import io.github.sudoitir.rahdar.platform.clusters.ServingNodes;
import io.github.sudoitir.rahdar.platform.clusters.SplitBrainStatus;
import io.github.sudoitir.rahdar.platform.clusters.WriteEvidence;
import io.github.sudoitir.rahdar.platform.scrape.DestinationNames;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator;
import io.github.sudoitir.rahdar.platform.scrape.QueueLocator.QueueLocation;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Transfer runs (ADR-0097): preview one with no broker side effect, execute it in the background,
 * stop, resume or return it, and read it back. Every action is authorised on both clusters; a target
 * cluster the operator cannot send to answers as one that does not exist.
 */
@Service
@RequiredArgsConstructor
public class TransferService {

    /** The request field that names the target, for a refusal. */
    private static final String TARGET = "target";

    static final Duration PREVIEW_LIFETIME = Duration.ofMinutes(10);
    static final String AUDIT_ACTION = "message.transfer";
    private static final String AUDIT_QUEUE = "SUBSCRIPTION";
    private static final String RUN_ID = "runId";
    private static final String ANYCAST = "ANYCAST";
    private static final int HISTORY = 100;

    private final TransferRunRepository runs;
    private final TransferRunMapper views;
    private final TransferRunner runner;
    private final TransferNodes nodes;
    private final ClusterDirectory directory;
    private final WriteEvidence capabilities;
    private final QueueLocator locator;
    private final ClusterAccessGuard access;
    private final PermissionResolver permissions;
    private final OperatorHandoff handoff;
    private final AuditService audit;
    private final SettingsService settings;
    private final ObjectMapper json;
    private final ReplicaRegistry replicas;
    private final OperationGate gate;
    private final ResourceIdTexts ids;
    private final LogTransferService logs;
    private final CreationRules rules;
    private final DestinationNames destinations;

    /**
     * What the gate holds of a transfer: the run, the plan it was previewed with (its hash, mode and ends, so an
     * approver reads them without opening the run) and the confirmations the operator gave.
     */
    record TransferExecuteParams(
            UUID clusterId,
            UUID runId,
            String planHash,
            TransferMode mode,
            String sourceQueue,
            UUID targetClusterId,
            String targetQueue,
            boolean override,
            List<String> acknowledged,
            String confirmSubscription) {}

    /**
     * What the gate holds of returning a move's held messages to their source.
     *
     * @param held how many messages are held
     * @param state where the run stood, so a request made before it was resumed or returned is refused
     */
    record TransferReturnParams(
            UUID clusterId,
            UUID runId,
            UUID sourceClusterId,
            String sourceNode,
            String sourceQueue,
            long held,
            String state) {}

    /**
     * What the gate holds of emptying a staging queue no run knows.
     *
     * @param target the id of the subscription the messages go to
     * @param messages how many it holds, or null when the broker did not say
     */
    record OrphanReturnParams(
            UUID clusterId,
            UUID nodeId,
            String nodeName,
            String stagingQueue,
            String target,
            String address,
            Long messages) {}

    // ---- preview -----------------------------------------------------------

    /**
     * Resolve both ends, freeze the selection at now, estimate it, and check the target can accept it.
     * Reads only: no staging queue is created and no message is touched. Writes no audit event.
     */
    public TransferRunView preview(UUID clusterId, TransferPreviewRequest request) {
        TransferMode mode = request.mode();
        String sourceName = ResourceIds.nameOf(request.source());
        access.requireResource(clusterId, ResourceRef.subscription(sourceName), mode.sourcePermission());
        access.requireVisible(request.targetClusterId());
        requireSubscription(clusterId, request.source());
        Target named = targetOf(request);
        TransferSelection selection = normalise(request.selection(), nodes.staging(clusterId));

        ClusterNode source = nodes.node(clusterId, request.sourceNodeId());
        ClusterNode target = nodes.node(request.targetClusterId(), request.targetNodeId());
        requireManaged(source);
        requireManaged(target);
        QueueLocation from = locate(clusterId, sourceName, source)
                .orElseThrow(() -> new NotFoundException("subscription", request.source()));
        Optional<QueueLocation> to = locate(request.targetClusterId(), named.name(), target);
        String targetAddress = authorisedTargetAddress(request.targetClusterId(), named, to);
        String targetRoutingType = to.map(QueueLocation::routingType).orElse(ANYCAST);
        boolean sameCluster = clusterId.equals(request.targetClusterId());
        boolean sameNode = sameCluster && source.getNativeNodeId().equals(target.getNativeNodeId());
        Instant t0 = Instant.now();

        TransferAcceptance acceptance = nodes.acceptance(source);
        TransferSource fromQueue = new TransferSource(from.address(), from.queueName(), from.routingType());
        AcceptanceFacts sourceFacts = acceptance.read(source.getClusterId(), source.getId(), fromQueue);
        Long count = estimate(source, fromQueue, selection, t0, sourceFacts);
        Long bytes = projectedBytes(count, sourceFacts);

        boolean targetLive = TransferNodes.live(target);
        AcceptanceFacts targetFacts = targetLive
                ? nodes.acceptance(target)
                        .read(
                                target.getClusterId(),
                                target.getId(),
                                new TransferSource(targetAddress, named.name(), targetRoutingType))
                : null;
        int threshold = settings.intValue(TransferSettings.CAPACITY_THRESHOLD_PERCENT);
        List<Finding> findings = new ArrayList<>(nodes
                .acceptance(target)
                .evaluate(
                        targetFacts,
                        new AcceptanceInput(
                                count,
                                bytes,
                                sameNode && from.queueName().equals(named.name()),
                                sameCluster,
                                targetLive,
                                TransferNodes.backup(target),
                                target.getSplitBrain() == SplitBrainStatus.CRITICAL,
                                threshold),
                        targetAddress,
                        named.name())
                .stream()
                .map(TransferService::finding)
                .toList());
        findings.addAll(capabilityFindings(mode, clusterId, source, target, sameNode));
        sizeEstimateFinding(bytes, sourceFacts).ifPresent(findings::add);
        if (count == null && sourceFacts.messageCount() != null) {
            findings.add(new Finding(
                    FindingKind.UNKNOWN,
                    "selection-size",
                    ("Queue %s holds %d messages, more than the %d the broker looks at to count a filter"
                                    + " (management-browse-page-size), so how many match is not known until the run"
                                    + " counts them. Running it needs the safety-cap override.")
                            .formatted(from.queueName(), sourceFacts.messageCount(), sourceFacts.filterCountLimit()),
                    null));
        }

        Instant now = Instant.now();
        TransferRunEntity run = runs.save(TransferRunEntity.builder()
                .mode(mode)
                .sourceClusterId(clusterId)
                .sourceNodeId(source.getId())
                .sourceNodeName(source.getName())
                .sourceNativeNodeId(source.getNativeNodeId())
                .sourceQueue(from.queueName())
                .sourceAddress(from.address())
                .sourceRoutingType(from.routingType())
                .targetClusterId(request.targetClusterId())
                .targetNodeId(target.getId())
                .targetNodeName(target.getName())
                .targetNativeNodeId(target.getNativeNodeId())
                .targetQueue(named.name())
                .targetAddress(targetAddress)
                .targetRoutingType(targetRoutingType)
                .sameNode(sameNode)
                .selection(json.writeValueAsString(selection))
                .findings(json.writeValueAsString(findings))
                .t0(t0)
                .planHash(new Plan(mode, source, target, from.queueName(), named.name(), targetAddress, selection, t0)
                        .hash())
                .estimate(count)
                .estimateBytes(bytes)
                .username(handoff.capture().actor().displayName())
                .previewedBy(handoff.capture().actor().userId())
                .createdAt(now)
                .expiresAt(now.plus(PREVIEW_LIFETIME))
                .build());
        return view(run);
    }

    private static TransferSelection normalise(TransferSelection selection, TransferStaging staging) {
        return switch (selection.kind()) {
            case IDS -> {
                if (selection.ids() == null || selection.ids().isEmpty()) {
                    throw new TransferRefusedException(
                            TransferProblems.TRANSFER_NOTHING_SELECTED, "No message id was given.");
                }
                yield new TransferSelection(SelectionKind.IDS, List.copyOf(new LinkedHashSet<>(selection.ids())), null);
            }
            case FILTER -> {
                if (selection.filter() == null || selection.filter().isBlank()) {
                    throw new TransferRefusedException(
                            TransferProblems.TRANSFER_NOTHING_SELECTED,
                            "A filter selection needs a filter. Choose the whole queue instead to take everything.");
                }
                if (!staging.isCompleteFilter(selection.filter())) {
                    throw new TransferRefusedException(
                            TransferProblems.TRANSFER_INVALID_FILTER,
                            "The filter is not one complete selector expression, so it cannot be limited to the"
                                    + " messages that existed when the transfer started. Check its parentheses and"
                                    + " quotes.");
                }
                yield new TransferSelection(
                        SelectionKind.FILTER, null, selection.filter().strip());
            }
            case ALL -> new TransferSelection(SelectionKind.ALL, null, null);
        };
    }

    /** The queue's copy on this node, or on another endpoint of the same broker node. */
    private Optional<QueueLocation> locate(UUID clusterId, String queue, ClusterNode node) {
        List<UUID> sameBroker = directory.nodes(clusterId).stream()
                .filter(n -> node.getNativeNodeId().equals(n.getNativeNodeId()))
                .map(ClusterNode::getId)
                .toList();
        List<QueueLocation> found = locator.locate(clusterId, queue);
        return found.stream()
                .filter(l -> l.nodeId().equals(node.getId()))
                .findFirst()
                .or(() -> found.stream()
                        .filter(l -> sameBroker.contains(l.nodeId()))
                        .findFirst());
    }

    /** A transfer's target: the subscription that takes the messages, and the destination the operator named, if any. */
    record Target(String name, String destination) {}

    /** The target a request names: a subscription is taken as it is; a destination is the one its subscription of that name sits at. */
    Target targetOf(TransferPreviewRequest request) {
        ResourceType type = ids.typeOf(request.targetClusterId(), request.target())
                .orElseThrow(() -> new TransferRefusedException(
                        TransferProblems.TRANSFER_TARGET_UNKNOWN,
                        "%s is not a subscription or a destination of the target cluster."
                                .formatted(request.target())));
        String name = ResourceIds.nameOf(request.target());
        return switch (type) {
            case SUBSCRIPTION -> new Target(name, null);
            case DESTINATION -> new Target(name, name);
        };
    }

    /** Refuses an id that does not name a subscription of the cluster. */
    private void requireSubscription(UUID clusterId, String id) {
        if (ids.typeOf(clusterId, id)
                .filter(t -> t == ResourceType.SUBSCRIPTION)
                .isEmpty()) {
            throw new TransferRefusedException(
                    TransferProblems.TRANSFER_NOT_A_SUBSCRIPTION,
                    "%s is not a subscription of this cluster.".formatted(id));
        }
    }

    /** A node takes part when it has been read and Rahdar can manage it: by its management URL, or through the connection for Kafka. */
    void requireManaged(ClusterNode node) {
        if (node.getNativeNodeId() == null || !nodes.manageable(node)) {
            throw new TransferRefusedException(
                    TransferProblems.TRANSFER_NODE_UNMANAGED,
                    "Node %s has not been read yet or has no management URL, so it cannot take part in a transfer."
                            .formatted(node.getName()));
        }
    }

    /**
     * The destination a transfer sends to, and whether the caller may send there. Messages go to the target
     * subscription, so the destination is the one that subscription is bound to, never one the caller names: a
     * subscription that exists is read and sent to through its own destination, and naming another destination is
     * refused. A subscription the broker would create is checked as a creation, under the destination named
     * (default: the subscription's own name). The not-found of a target the caller cannot read names neither the
     * subscription nor the destination.
     */
    String authorisedTargetAddress(UUID cluster, Target target, Optional<QueueLocation> to) {
        String supplied = target.destination();
        if (to.isPresent()) {
            String bound = to.get().address();
            access.requireAll(
                    cluster,
                    List.of(
                            new Requirement(ResourceRef.subscription(target.name()), Permissions.SUBSCRIPTION_READ),
                            new Requirement(ResourceRef.destination(bound), MessagePermissions.MESSAGE_SEND)));
            if (supplied != null && !supplied.equals(bound)) {
                throw new TransferRefusedException(
                        TransferProblems.TRANSFER_TARGET_DESTINATION,
                        "Subscription %s is bound to destination %s, not %s. Name the subscription to send to its own."
                                .formatted(target.name(), bound, supplied));
            }
            return bound;
        }
        String destination = supplied != null ? supplied : target.name();
        access.requireCreate(cluster, ResourceRef.subscription(target.name()), ResourcePermissions.SUBSCRIPTION_CREATE);
        access.requireAll(
                cluster,
                List.of(new Requirement(ResourceRef.destination(destination), MessagePermissions.MESSAGE_SEND)));
        requireNamesAllowed(cluster, target.name(), destination);
        return destination;
    }

    /**
     * Refuses a target the creation rules do not allow, when the broker would create it. A queue or destination the
     * cluster has already, on any node, is not a new name.
     */
    private void requireNamesAllowed(UUID cluster, String subscription, String destination) {
        if (!rules.allowsName(cluster, subscription)
                && locator.locate(cluster, subscription).isEmpty()) {
            rules.requireName(cluster, TARGET, subscription);
        }
        if (!rules.allowsName(cluster, destination) && !destinations.exists(cluster, destination)) {
            rules.requireName(cluster, TARGET, destination);
        }
    }

    /**
     * The selection's size, or null when it is not known. Exact for ids, and for the whole queue its
     * depth. A filter's count is the broker's {@code countMessages}, which looks at no more than the
     * address's {@code management-browse-page-size} messages: on a deeper queue it would under-count,
     * so the size is then unknown.
     */
    private Long estimate(
            ClusterNode node, TransferSource from, TransferSelection selection, Instant t0, AcceptanceFacts source) {
        return switch (selection.kind()) {
            case IDS -> (long) selection.ids().size();
            case ALL -> source.messageCount();
            case FILTER -> {
                if (source.messageCount() == null || source.messageCount() > source.filterCountLimit()) {
                    yield null;
                }
                try {
                    yield nodes.staging(node)
                            .countSelected(node.getClusterId(), node.getId(), from, selection.filter(), t0);
                } catch (BrokerConnectionException _) {
                    yield null;
                }
            }
        };
    }

    /** Says, when the projected size is an estimate, that it is: the capacity check runs on it, not on a measure. */
    static Optional<Finding> sizeEstimateFinding(Long bytes, AcceptanceFacts source) {
        if (bytes == null || !source.persistentSizeIsEstimate()) {
            return Optional.empty();
        }
        return Optional.of(new Finding(
                FindingKind.UNKNOWN,
                "size-estimate",
                ("The size of the selection (about %d bytes) is an estimate: the source broker reports no size for a queue,"
                                + " so it is the mean size of a sample of the queue's messages times the count. The target's"
                                + " capacity check ran on it.")
                        .formatted(bytes),
                null));
    }

    /** The count times the source queue's mean persistent message size; null when either is unknown. */
    static Long projectedBytes(Long count, AcceptanceFacts source) {
        if (count == null
                || source.persistentSize() == null
                || source.messageCount() == null
                || source.messageCount() <= 0) {
            return null;
        }
        return count * (source.persistentSize() / source.messageCount());
    }

    /** What the nodes' connectivity and Rahdar's rights on them say, beside the target's own verdict. */
    private List<Finding> capabilityFindings(
            TransferMode mode, UUID clusterId, ClusterNode source, ClusterNode target, boolean sameNode) {
        List<Finding> out = new ArrayList<>();
        if (!TransferNodes.live(source) || TransferNodes.backup(source)) {
            out.add(new Finding(
                    FindingKind.REFUSE,
                    "source-not-live",
                    "The source node %s is not live now, so its messages cannot be taken.".formatted(source.getName()),
                    null));
        }
        if (mode == TransferMode.COPY || !sameNode) {
            coreFindings(sameNode ? List.of(source) : List.of(source, target), source, out);
        }
        if (mode == TransferMode.MOVE) {
            moveFindings(clusterId, sameNode, out);
        }
        return out;
    }

    private static void coreFindings(List<ClusterNode> nodes, ClusterNode source, List<Finding> out) {
        for (ClusterNode node : nodes) {
            if (node.getDataUrl() == null) {
                out.add(new Finding(
                        FindingKind.REFUSE,
                        node == source ? "source-no-core" : "target-no-core",
                        "Node %s has no Core connection, which a transfer relays messages over."
                                .formatted(node.getName()),
                        BrokerXmlSnippets.CORE_ACCEPTOR));
            }
        }
    }

    private void moveFindings(UUID clusterId, boolean sameNode, List<Finding> out) {
        if (capabilities.managementWrite(clusterId).isEmpty()) {
            out.add(new Finding(
                    FindingKind.UNKNOWN,
                    "management-write",
                    "Whether the source broker allows Rahdar's management writes has not been"
                            + " established yet; a move needs them.",
                    BrokerXmlSnippets.MANAGEMENT_SECURITY_SETTING));
        }
        if (!sameNode) {
            out.add(new Finding(
                    FindingKind.UNKNOWN,
                    "staging-rights",
                    "A move parks its messages in a queue named %s<run> on the source broker. Whether Rahdar's"
                                    .formatted(RahdarNames.TRANSFER_PREFIX)
                            + " broker user may create and consume it is known only when the run starts; it"
                            + " fails then, before moving anything, if it may not.",
                    BrokerXmlSnippets.STAGING_SECURITY_SETTING));
        }
    }

    /** What the run will do: both ends, the mode, the selection, and its frozen moment. */
    private record Plan(
            TransferMode mode,
            ClusterNode source,
            ClusterNode target,
            String sourceQueue,
            String targetQueue,
            String targetAddress,
            TransferSelection selection,
            Instant t0) {

        /** SHA-256 over the plan, so an execute can only run what the preview showed. */
        String hash() {
            String plan = String.join(
                    "\n",
                    mode.name(),
                    source.getClusterId().toString(),
                    source.getNativeNodeId(),
                    sourceQueue,
                    target.getClusterId().toString(),
                    target.getNativeNodeId(),
                    targetQueue,
                    targetAddress,
                    selection.kind().name(),
                    String.valueOf(selection.ids()),
                    String.valueOf(selection.filter()),
                    Long.toString(t0.toEpochMilli()));
            try {
                return HexFormat.of()
                        .formatHex(MessageDigest.getInstance("SHA-256").digest(plan.getBytes(StandardCharsets.UTF_8)));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    // ---- execute, stop, resume, return ---------------------------------------

    /**
     * Start the previewed run in the background and return at once. Refused when the plan is not the one
     * previewed, the preview expired or already ran, the preview refused the transfer, a warning was not
     * acknowledged, a move was not confirmed by its source queue's name, the selection is over the cap
     * without the override, another run is active on the source queue, or too many runs are active.
     */
    public TransferRunView execute(UUID clusterId, UUID runId, TransferExecuteRequest request) {
        TransferRunEntity run = load(clusterId, runId);
        return gatedExecute(executeParams(clusterId, run, request), run, request);
    }

    /** Everything {@link #execute} checks before it starts, and what the gate then holds. */
    private TransferExecuteParams executeParams(UUID clusterId, TransferRunEntity run, TransferExecuteRequest request) {
        requireRunPermissions(run);
        if (run.getState() != TransferState.PREVIEWED) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_RUN_STARTED,
                    "This transfer has already been started. Preview again to run it again.");
        }
        if (!run.getPlanHash().equals(request.planHash())) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_PLAN_MISMATCH,
                    "This is not the plan that was previewed. Preview again and confirm what it shows.");
        }
        if (Instant.now().isAfter(run.getExpiresAt())) {
            throw new TransferRefusedException(
                    TransferProblems.TRANSFER_PREVIEW_EXPIRED,
                    "This preview expired at %s; the queues may have changed since. Preview again."
                            .formatted(run.getExpiresAt()));
        }
        List<Finding> findings = findings(run);
        List<String> refusals = findings.stream()
                .filter(f -> f.kind() == FindingKind.REFUSE)
                .map(Finding::words)
                .toList();
        if (!refusals.isEmpty()) {
            throw new TransferRefusedException(TransferProblems.TRANSFER_REFUSED, String.join(" ", refusals));
        }
        Set<String> acknowledged = request.acknowledged() == null ? Set.of() : Set.copyOf(request.acknowledged());
        List<String> missing = findings.stream()
                .filter(f -> f.kind() == FindingKind.WARN && !acknowledged.contains(f.code()))
                .map(Finding::code)
                .toList();
        if (!missing.isEmpty()) {
            throw new TransferRefusedException(
                    TransferProblems.TRANSFER_UNACKNOWLEDGED,
                    "Acknowledge every warning the preview raised before running it: " + String.join(", ", missing)
                            + ".");
        }
        if (run.getMode() == TransferMode.MOVE && !run.getSourceQueue().equals(request.confirmSubscription())) {
            throw new TransferRefusedException(
                    TransferProblems.TRANSFER_CONFIRMATION_MISMATCH,
                    "Send the source subscription's name, %s, as confirmSubscription to confirm the move."
                            .formatted(run.getSourceQueue()));
        }
        long cap = settings.intValue(BrokerSettings.BULK_CAP);
        if (!request.override() && run.getEstimate() == null) {
            throw new TransferRefusedException(
                    TransferProblems.TRANSFER_SIZE_UNKNOWN,
                    "How many messages this transfer selects is not known, so it cannot be held to the safety cap"
                            + " of %d. Confirm the override to run it.".formatted(cap));
        }
        if (!request.override() && run.getEstimate() > cap) {
            throw new BulkCapExceededException(run.getEstimate(), cap);
        }

        return new TransferExecuteParams(
                clusterId,
                run.getId(),
                run.getPlanHash(),
                run.getMode(),
                run.getSourceQueue(),
                run.getTargetClusterId(),
                run.getTargetQueue(),
                request.override(),
                request.acknowledged() == null ? List.of() : List.copyOf(request.acknowledged()),
                request.confirmSubscription());
    }

    /**
     * What starting this previewed run would be held as, checked as {@link #executeRun} checks it. The plan is the
     * run's own: whoever runs it by type is held to what that preview showed by its etag.
     */
    TransferExecuteParams planExecute(
            UUID clusterId, UUID runId, boolean override, List<String> acknowledged, String confirmSubscription) {
        TransferRunEntity run = load(clusterId, runId);
        TransferExecuteRequest request =
                new TransferExecuteRequest(run.getPlanHash(), override, acknowledged, confirmSubscription);
        return run.log() ? logs.executeParams(clusterId, run, request) : executeParams(clusterId, run, request);
    }

    /** Keeps the preview of a held run until the hold ends, so the approved run can still start. */
    void keepPreview(UUID runId, Instant heldUntil) {
        runs.extendPreview(runId, heldUntil.plus(PREVIEW_LIFETIME));
    }

    /**
     * What a transfer would do, read from the previewed plan: its messages, and the plan's hash as the gate's state
     * key, so a plan that changed since it was requested is refused when it would start.
     */
    public Reach reach(UUID clusterId, UUID runId) {
        TransferRunEntity run = load(clusterId, runId);
        if (run.log()) {
            logs.requirePermissions(run);
            return new Reach(run.getEstimate(), run.getPlanHash());
        }
        requireRunPermissions(run);
        return new Reach(run.getEstimate(), run.getPlanHash());
    }

    /** A preview, as the gate reads it; {@code messages} is {@code null} when the selection's size is not known. */
    public record Reach(Long messages, String planHash) {}

    /**
     * Starts the run through the approval gate as {@code transfer.execute}. Held, the preview is kept until the hold
     * ends, so the approved run can still start.
     */
    @Gated("transfer.execute")
    private TransferRunView gatedExecute(
            TransferExecuteParams params, TransferRunEntity run, TransferExecuteRequest request) {
        try {
            return gate.run(Operation.of(params), () -> start(run, request));
        } catch (OperationHeldException e) {
            keepPreview(run.getId(), e.expiresAt());
            throw e;
        }
    }

    private TransferRunView start(TransferRunEntity preview, TransferExecuteRequest request) {
        if (!preview.log()) {
            // The rules may have changed since the preview, above all while the run waited for approval.
            requireNamesAllowed(preview.getTargetClusterId(), preview.getTargetQueue(), preview.getTargetAddress());
        }
        UUID runId = preview.getId();
        Operator operator = handoff.capture();
        claim(preview, Set.of(TransferState.PREVIEWED), TransferState.RUNNING);
        TransferRunEntity run = reload(runId);
        run.begin(
                TransferState.RUNNING,
                operator.actor().displayName(),
                operator.principal().userId(),
                replicas.id(),
                Instant.now());
        run.overrideCap(request.override());
        beginAudit(run, operator, AUDIT_ACTION, auditParams(run));
        run = runs.save(run);
        runner.start(run.getId(), operator);
        return view(run);
    }

    /** Ask a running run to stop: the batch in flight finishes, then the run stops, resumable. */
    public TransferRunView stop(UUID clusterId, UUID runId) {
        TransferRunEntity run = load(clusterId, runId);
        requireRunPermissions(run);
        boolean here = runner.requestStop(runId);
        if (!here && !run.getState().active()) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_RUN_NOT_RUNNING,
                    "This transfer is not running, so there is nothing to stop.");
        }
        // Recorded on the run, so a signal that is lost cannot leave it running (ADR-0152).
        runs.requestStop(runId, Instant.now());
        if (!here) {
            // Executing on another replica: every replica hears it at once, the executing one acts.
            runner.signalStop(runId);
        }
        Operator operator = handoff.capture();
        AuditEvent event = childOf(
                run.getAuditEventId(),
                () -> audit.begin(
                        operator.actor(),
                        AUDIT_ACTION + ".stop",
                        AUDIT_QUEUE,
                        run.getSourceQueue(),
                        run.getSourceClusterId(),
                        run.getSourceNodeId(),
                        Map.of(RUN_ID, runId.toString()),
                        false));
        audit.succeed(event, 0);
        return view(run);
    }

    /** Continue a stopped, interrupted or failed run where it left off. */
    public TransferRunView resume(UUID clusterId, UUID runId) {
        TransferRunEntity run = load(clusterId, runId);
        requireRunPermissions(run);
        requireResumable(run);
        Operator operator = handoff.capture();
        String failure = run.failure();
        claim(run, TransferState.RESUMABLE, TransferState.RUNNING);
        run = reload(runId);
        Long previous = run.getAuditEventId();
        run.begin(
                TransferState.RUNNING,
                operator.actor().displayName(),
                operator.principal().userId(),
                replicas.id(),
                Instant.now());
        run.resumedAfter(failure);
        TransferRunEntity resumed = run;
        childOf(previous, () -> {
            beginAudit(resumed, operator, AUDIT_ACTION + ".resume", auditParams(resumed));
            return null;
        });
        run = runs.save(run);
        runner.start(run.getId(), operator);
        return view(run);
    }

    /** Put every message a stopped, interrupted or failed move holds in staging back on its source queue. */
    public TransferRunView returnToSource(UUID clusterId, UUID runId) {
        return gatedReturn(planReturn(clusterId, runId));
    }

    /** What {@link #returnToSource} would do, once the caller may do it and the run holds messages. */
    TransferReturnParams planReturn(UUID clusterId, UUID runId) {
        TransferRunEntity found = load(clusterId, runId);
        if (found.log()) {
            logs.requireReadable(found);
            throw new ConflictException(BrokerProblems.ACTION_UNAVAILABLE, LogTransferService.RETURN_UNAVAILABLE);
        }
        TransferRunEntity run = returnable(clusterId, runId);
        requireResumable(run);
        if (run.getMode() != TransferMode.MOVE || run.isSameNode()) {
            throw new TransferRefusedException(
                    TransferProblems.TRANSFER_NOT_RETURNABLE,
                    "Only a move between two nodes holds messages in staging; this run holds none to return.");
        }
        return new TransferReturnParams(
                clusterId,
                runId,
                run.getSourceClusterId(),
                run.getSourceNodeName(),
                run.getSourceQueue(),
                heldBy(run),
                stateOf(run));
    }

    /** The run, for a caller who may move messages on its source and read both of its ends. */
    private TransferRunEntity returnable(UUID clusterId, UUID runId) {
        TransferRunEntity run = load(clusterId, runId);
        asRun(
                run,
                () -> access.requireResource(
                        run.getSourceClusterId(),
                        ResourceRef.subscription(run.getSourceQueue()),
                        MessagePermissions.MESSAGE_MOVE));
        requireReadable(run);
        return run;
    }

    private static long heldBy(TransferRunEntity run) {
        return Math.max(0, run.getStaged() - run.getDelivered() - run.getExpired() - run.getReturned());
    }

    /** Where the run stands: each time it runs again it has another audit event. */
    private static String stateOf(TransferRunEntity run) {
        return run.getState() + "|" + run.getAuditEventId() + "|" + heldBy(run);
    }

    /** What the return would put back now, for the gate, as the caller who must be allowed to. */
    Effect effectOf(TransferReturnParams p) {
        TransferRunEntity run = returnable(p.clusterId(), p.runId());
        return new Effect(heldBy(run), "messages", stateOf(run), null);
    }

    /** Runs an approved return as its requester. */
    void replay(TransferReturnParams p) {
        returnable(p.clusterId(), p.runId());
        gatedReturn(p);
    }

    @Gated("transfer.return")
    private TransferRunView gatedReturn(TransferReturnParams params) {
        return gate.run(Operation.of(params), () -> startReturn(params));
    }

    private TransferRunView startReturn(TransferReturnParams p) {
        UUID runId = p.runId();
        TransferRunEntity run = load(p.clusterId(), runId);
        if (!stateOf(run).equals(p.state())) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_RUN_STATE,
                    "This transfer changed state meanwhile. Reload it and try again.");
        }
        Operator operator = handoff.capture();
        String failure = run.failure();
        claim(run, TransferState.RESUMABLE, TransferState.RETURNING);
        run = reload(runId);
        Long previous = run.getAuditEventId();
        run.begin(
                TransferState.RETURNING,
                operator.actor().displayName(),
                operator.principal().userId(),
                replicas.id(),
                Instant.now());
        run.resumedAfter(failure);
        TransferRunEntity returning = run;
        AuditEvent event = childOf(
                previous,
                () -> audit.begin(
                        operator.actor(),
                        AUDIT_ACTION + ".return",
                        AUDIT_QUEUE,
                        returning.getSourceQueue(),
                        returning.getSourceClusterId(),
                        returning.getSourceNodeId(),
                        Map.of(RUN_ID, runId.toString(), "stagingQueue", RahdarNames.stagingQueue(runId)),
                        false));
        run.attachAudit(event.getId(), null);
        run = runs.save(run);
        runner.start(run.getId(), operator);
        return view(run);
    }

    private void requireResumable(TransferRunEntity run) {
        if (!run.getState().resumable()) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_RUN_NOT_RESUMABLE,
                    "This transfer is %s; only a stopped, interrupted or failed run can be resumed or returned."
                            .formatted(run.getState()));
        }
    }

    /**
     * Move the run from {@code from} to {@code to}, once. Refused when too many runs are active, when
     * another run is active on the same source queue, or when the run is no longer in {@code from}.
     */
    private void claim(TransferRunEntity run, Collection<TransferState> from, TransferState to) {
        int max = settings.intValue(TransferSettings.MAX_CONCURRENT_RUNS);
        if (runs.countByStateIn(TransferState.ACTIVE) >= max) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_CONCURRENCY_LIMIT,
                    "%d transfers are already running, the most allowed at once (transfer.max-concurrent-runs)."
                                    .formatted(max)
                            + " Wait for one to finish.");
        }
        try {
            if (runs.claim(run.getId(), from, to, replicas.id()) == 0) {
                throw new ConflictException(
                        TransferProblems.TRANSFER_RUN_STATE,
                        "This transfer changed state meanwhile. Reload it and try again.");
            }
        } catch (DataIntegrityViolationException _) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_RUN_IN_PROGRESS,
                    "Another transfer is running from queue %s. Wait for it to finish, or stop it."
                            .formatted(run.getSourceQueue()));
        }
    }

    /** The segment's audit event on the source cluster, and its linked event on the target cluster. */
    private void beginAudit(TransferRunEntity run, Operator operator, String action, Map<String, ?> params) {
        AuditEvent source = audit.begin(
                operator.actor(),
                action,
                AUDIT_QUEUE,
                run.getSourceQueue(),
                run.getSourceClusterId(),
                run.getSourceNodeId(),
                params,
                false);
        AuditEvent target = childOf(
                source.getId(),
                () -> audit.begin(
                        operator.actor(),
                        action + ".in",
                        AUDIT_QUEUE,
                        run.getTargetQueue(),
                        run.getTargetClusterId(),
                        run.getTargetNodeId(),
                        params,
                        false));
        run.attachAudit(source.getId(), target.getId());
    }

    private static <T> T childOf(Long parent, ScopedValue.CallableOp<T, RuntimeException> action) {
        return parent == null
                ? action.call()
                : ScopedValue.where(AuditScope.PARENT, parent).call(action);
    }

    private Map<String, Object> auditParams(TransferRunEntity run) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put(RUN_ID, run.getId().toString());
        params.put("mode", run.getMode().name());
        params.put("source", run.getSourceNodeName() + "/" + run.getSourceQueue());
        params.put("target", run.getTargetNodeName() + "/" + run.getTargetQueue());
        params.put("targetClusterId", run.getTargetClusterId().toString());
        params.put("selection", selection(run));
        params.put("t0", run.getT0().toString());
        params.put("estimate", run.getEstimate());
        params.put("overrideCap", run.isOverrideCap());
        return params;
    }

    // ---- either engine ---------------------------------------------------------

    /** Previews a copy on a log; a queue transfer is previewed by {@link #preview}. */
    public TransferRun previewLog(UUID clusterId, LogTransferPreviewRequest request) {
        return logs.preview(clusterId, request);
    }

    /** Starts the run, whichever engine it uses. */
    public TransferRun executeRun(UUID clusterId, UUID runId, TransferExecuteRequest request) {
        TransferRunEntity run = load(clusterId, runId);
        return run.log() ? logs.execute(clusterId, run, request) : execute(clusterId, runId, request);
    }

    /**
     * Starts the previewed log run of this plan hash, acknowledging the warnings the preview showed: the hash is the
     * confirmation of what that preview said. A plan that is not previewed, or whose preview expired, is refused.
     */
    public TransferRun executeByPlan(UUID clusterId, String planHash) {
        UUID userId = handoff.capture().actor().userId();
        List<TransferRunEntity> mine = userId == null
                ? List.of()
                : runs
                        .findBySourceClusterIdAndPlanHashAndStateAndPreviewedByOrderByCreatedAtDescIdAsc(
                                clusterId, planHash, TransferState.PREVIEWED, userId)
                        .stream()
                        .filter(TransferRunEntity::log)
                        .toList();
        // The same plan previewed twice by one user is one plan: the newest preview is the one that runs.
        TransferRunEntity run = mine.stream()
                .findFirst()
                .orElseThrow(() -> new ConflictException(
                        CoreProblems.STALE_PREVIEW,
                        "No preview has this plan hash. Run a dry run and send its planHash."));
        List<String> warnings = logs.findings(run).stream()
                .filter(f -> f.kind() == FindingKind.WARN)
                .map(Finding::code)
                .toList();
        return logs.execute(clusterId, run, new TransferExecuteRequest(planHash, false, warnings, null));
    }

    public TransferRun stopRun(UUID clusterId, UUID runId) {
        TransferRunEntity run = load(clusterId, runId);
        return run.log() ? logs.stop(clusterId, run) : stop(clusterId, runId);
    }

    public TransferRun resumeRun(UUID clusterId, UUID runId) {
        TransferRunEntity run = load(clusterId, runId);
        return run.log() ? logs.resume(clusterId, run) : resume(clusterId, runId);
    }

    /** A log run keeps what it copied, so there is nothing to return (409). */
    public TransferRun returnRun(UUID clusterId, UUID runId) {
        TransferRunEntity run = load(clusterId, runId);
        if (run.log()) {
            throw new ConflictException(BrokerProblems.ACTION_UNAVAILABLE, LogTransferService.RETURN_UNAVAILABLE);
        }
        return returnToSource(clusterId, runId);
    }

    public TransferRun getRun(UUID clusterId, UUID runId) {
        access.requireVisible(clusterId);
        TransferRunEntity run = load(clusterId, runId);
        if (run.log()) {
            logs.requireReadable(run);
            return logs.view(run);
        }
        return get(clusterId, runId);
    }

    /** Runs of both engines where this cluster is the source or the target, newest first. */
    public List<TransferRun> historyRuns(UUID clusterId) {
        access.requireVisible(clusterId);
        List<TransferRun> out = new ArrayList<>(history(clusterId));
        runs.history(clusterId, Limit.of(HISTORY)).stream()
                .filter(TransferRunEntity::log)
                .filter(logs::mayRead)
                .forEach(r -> out.add(logs.view(r)));
        out.sort(Comparator.comparing(TransferService::createdAt).reversed());
        return out;
    }

    private static Instant createdAt(TransferRun run) {
        return switch (run) {
            case TransferRunView r -> r.createdAt();
            case LogTransferRunView r -> r.createdAt();
        };
    }

    /** The gate's one-line summary of a held log run, or empty for a queue transfer. */
    public Optional<String> logSummary(UUID clusterId, UUID runId) {
        return runs.findById(runId).filter(TransferRunEntity::log).map(logs::summary);
    }

    // ---- read ---------------------------------------------------------------

    public TransferRunView get(UUID clusterId, UUID runId) {
        access.requireVisible(clusterId);
        TransferRunEntity run = load(clusterId, runId);
        requireReadable(run);
        return view(run);
    }

    /** Runs where this cluster is the source or the target, newest first; a run whose queue or address the operator cannot read is left out. */
    public List<TransferRunView> history(UUID clusterId) {
        access.requireVisible(clusterId);
        return runs.history(clusterId, Limit.of(HISTORY)).stream()
                .filter(r -> !r.log())
                .filter(r -> permissions.can(
                                r.getSourceClusterId(),
                                ResourceRef.subscription(r.getSourceQueue()),
                                Permissions.SUBSCRIPTION_READ)
                        && permissions.can(
                                r.getTargetClusterId(),
                                ResourceRef.destination(r.getTargetAddress()),
                                Permissions.DESTINATION_READ))
                .map(this::view)
                .toList();
    }

    // ---- orphaned staging ------------------------------------------------------

    /** Staging queues on this cluster's live nodes that no run knows: left by a run whose record is gone. */
    public List<OrphanView> orphans(UUID clusterId) {
        access.requireCluster(clusterId, Permissions.CLUSTER_READ);
        List<OrphanView> out = new ArrayList<>();
        for (ClusterNode node : ServingNodes.from(directory.nodes(clusterId))) {
            if (!TransferNodes.live(node)) {
                continue;
            }
            try {
                for (String queue : nodes.staging(node).list(node.getClusterId(), node.getId())) {
                    UUID runId = runIdOf(queue);
                    if (runId != null && runs.existsById(runId)) {
                        continue;
                    }
                    out.add(new OrphanView(node.getId(), node.getName(), queue, depth(node, queue)));
                }
            } catch (BrokerConnectionException _) {
                // A node that cannot be read shows none; its orphans are still there for the next look.
            }
        }
        return out;
    }

    /** Put an orphaned staging queue's messages on a queue of the same node, then remove the staging queue. */
    public OrphanReturnView returnOrphan(UUID clusterId, OrphanReturnRequest request) {
        return gatedOrphanReturn(planOrphanReturn(clusterId, request));
    }

    /** What {@link #returnOrphan} would do, once the caller may do it and no run owns the staging queue. */
    OrphanReturnParams planOrphanReturn(UUID clusterId, OrphanReturnRequest request) {
        // A staging queue is named by no team's pattern, so only a grant that reaches the cluster passes; the queue the
        // messages go back into is read and sent to through its own address, as in a transfer.
        access.requireVisible(clusterId);
        String target = ResourceIds.nameOf(request.target());
        requireSubscription(clusterId, request.target());
        String returnAddress = locator.locate(clusterId, target).stream()
                .findFirst()
                .map(QueueLocation::address)
                .orElseThrow(() -> access.unreadableAmongSeveral(clusterId));
        access.requireAll(
                clusterId,
                List.of(
                        new Requirement(
                                ResourceRef.subscription(request.stagingQueue()), MessagePermissions.MESSAGE_MOVE),
                        new Requirement(ResourceRef.subscription(target), Permissions.SUBSCRIPTION_READ),
                        new Requirement(ResourceRef.destination(returnAddress), MessagePermissions.MESSAGE_SEND)));
        ClusterNode node = nodes.node(clusterId, request.nodeId());
        String queue = request.stagingQueue();
        requireOrphaned(queue);
        return new OrphanReturnParams(
                clusterId, node.getId(), node.getName(), queue, request.target(), returnAddress, depth(node, queue));
    }

    private void requireOrphaned(String queue) {
        if (!queue.startsWith(RahdarNames.TRANSFER_PREFIX)) {
            throw new IllegalArgumentException(queue + " is not a Rahdar staging queue.");
        }
        UUID runId = runIdOf(queue);
        if (runId != null && runs.existsById(runId)) {
            throw new ConflictException(
                    TransferProblems.TRANSFER_NOT_ORPHANED,
                    "Staging queue %s belongs to transfer %s. Resume or return that run instead."
                            .formatted(queue, runId));
        }
    }

    private OrphanReturnParams orphanNow(OrphanReturnParams p) {
        return planOrphanReturn(p.clusterId(), new OrphanReturnRequest(p.nodeId(), p.stagingQueue(), p.target()));
    }

    /** What the staging queue holds now, for the gate, as the caller who must be allowed to empty it. */
    Effect effectOf(OrphanReturnParams p) {
        OrphanReturnParams now = orphanNow(p);
        return new Effect(
                now.messages() == null ? 0 : now.messages(),
                "messages",
                now.address() + "|" + now.messages(),
                now.messages() == null ? "How many messages it holds is not known." : null,
                now.messages() == null);
    }

    /** Runs an approved return as its requester. One that left messages behind is a failure of the request. */
    void replay(OrphanReturnParams p) {
        orphanNow(p);
        OrphanReturnView done = gatedOrphanReturn(p);
        if (!done.removed()) {
            throw new ConflictException(
                    BrokerProblems.PRECONDITION_REFUSED, keptBecause(done.remaining(), done.stagingQueue()));
        }
    }

    private static String keptBecause(long remaining, String queue) {
        return "%d messages are still in %s (in delivery or scheduled); it was kept.".formatted(remaining, queue);
    }

    @Gated("transfer.return-orphan")
    private OrphanReturnView gatedOrphanReturn(OrphanReturnParams params) {
        return gate.run(Operation.of(params), () -> emptyOrphan(params));
    }

    private OrphanReturnView emptyOrphan(OrphanReturnParams p) {
        // Run as the operator, which gives back the hold on the operation that capturing them took: nothing outlives
        // this.
        Operator operator = handoff.capture();
        return handoff.callAs(operator, () -> emptyOrphan(p, operator));
    }

    private OrphanReturnView emptyOrphan(OrphanReturnParams p, Operator operator) {
        UUID clusterId = p.clusterId();
        String queue = p.stagingQueue();
        String target = ResourceIds.nameOf(p.target());
        ClusterNode node = nodes.node(clusterId, p.nodeId());
        AuditEvent event = audit.begin(
                operator.actor(),
                AUDIT_ACTION + ".orphan-return",
                AUDIT_QUEUE,
                queue,
                clusterId,
                node.getId(),
                Map.of("stagingQueue", queue, "target", target),
                false);
        long returned = 0;
        try {
            TransferStaging broker = nodes.staging(node);
            int chunk = settings.intValue(TransferSettings.BATCH_SIZE);
            long moved;
            do {
                moved = broker.moveStaged(clusterId, node.getId(), queue, chunk, target);
                returned += moved;
            } while (moved >= chunk);
            boolean removed = broker.destroyIfEmpty(clusterId, node.getId(), queue);
            Long left = removed ? Long.valueOf(0) : depth(node, queue);
            long remaining = left == null ? 0 : left;
            if (removed) {
                audit.succeed(event, returned);
            } else {
                audit.failPartial(event, returned, keptBecause(remaining, queue));
            }
            return new OrphanReturnView(queue, returned, remaining, removed);
        } catch (RuntimeException e) {
            if (returned > 0) {
                audit.failPartial(event, returned, e.getMessage());
            } else {
                audit.fail(event, e.getMessage());
            }
            throw e;
        }
    }

    private Long depth(ClusterNode node, String queue) {
        try {
            return nodes.staging(node).stagedCount(node.getClusterId(), node.getId(), queue);
        } catch (BrokerConnectionException _) {
            return null;
        }
    }

    private static UUID runIdOf(String stagingQueue) {
        try {
            return UUID.fromString(stagingQueue.substring(RahdarNames.TRANSFER_PREFIX.length()));
        } catch (IllegalArgumentException | IndexOutOfBoundsException _) {
            return null;
        }
    }

    // ---- plumbing -------------------------------------------------------------

    private static Finding finding(AcceptanceFinding f) {
        return new Finding(FindingKind.valueOf(f.kind().name()), f.code(), f.words(), f.snippet());
    }

    /** A run this cluster is the source or target of; 404 otherwise. */
    private TransferRunEntity load(UUID clusterId, UUID runId) {
        return runs.findById(runId)
                .filter(r -> r.getSourceClusterId().equals(clusterId)
                        || r.getTargetClusterId().equals(clusterId))
                .orElseThrow(() -> new NotFoundException("transfer", runId));
    }

    private TransferRunEntity reload(UUID runId) {
        return runs.findById(runId).orElseThrow(() -> new NotFoundException("transfer", runId));
    }

    /** Acting on a run needs its mode's permission on the source queue and {@code message:send} on the target address. */
    private void requireRunPermissions(TransferRunEntity run) {
        asRun(run, () -> {
            access.requireResource(
                    run.getSourceClusterId(),
                    ResourceRef.subscription(run.getSourceQueue()),
                    run.getMode().sourcePermission());
            access.requireAll(
                    run.getTargetClusterId(),
                    List.of(
                            new Requirement(
                                    ResourceRef.subscription(run.getTargetQueue()), Permissions.SUBSCRIPTION_READ),
                            new Requirement(
                                    ResourceRef.destination(run.getTargetAddress()), MessagePermissions.MESSAGE_SEND)));
        });
    }

    /**
     * Runs a check on a run's queues and addresses, and answers a queue the caller may not read with the
     * run's own not-found: the run is not theirs to know, and its queues are not named.
     */
    private static void asRun(TransferRunEntity run, Runnable check) {
        try {
            check.run();
        } catch (NotFoundException _) {
            throw new NotFoundException("transfer", run.getId());
        }
    }

    /** A run is read through its source queue and its target address. */
    private void requireReadable(TransferRunEntity run) {
        asRun(run, () -> {
            access.requireResource(
                    run.getSourceClusterId(),
                    ResourceRef.subscription(run.getSourceQueue()),
                    Permissions.SUBSCRIPTION_READ);
            access.requireResource(
                    run.getTargetClusterId(),
                    ResourceRef.destination(run.getTargetAddress()),
                    Permissions.DESTINATION_READ);
        });
    }

    List<Finding> findings(TransferRunEntity run) {
        return json.readValue(run.getFindings(), new TypeReference<List<Finding>>() {});
    }

    TransferSelection selection(TransferRunEntity run) {
        return json.readValue(run.getSelection(), TransferSelection.class);
    }

    TransferRunView view(TransferRunEntity run) {
        TransferSelection selection = selection(run);
        boolean staged = run.getMode() == TransferMode.MOVE && !run.isSameNode();
        long held =
                staged ? Math.max(0, run.getStaged() - run.getDelivered() - run.getExpired() - run.getReturned()) : 0;
        Double rate = null;
        if (run.getState().active() && run.getStartedAt() != null) {
            double seconds = Duration.between(run.getStartedAt(), Instant.now()).toMillis() / 1000.0;
            rate = seconds > 0 ? run.getDelivered() / seconds : null;
        }
        List<String> notes = new ArrayList<>();
        notes.add("Messages published over AMQP, MQTT, STOMP or OpenWire arrive in their Core form.");
        if (run.getMode() == TransferMode.MOVE) {
            notes.add("A move clears each message's expiration, as the broker's own move does, so moved messages"
                    + " never expire on the target. A copy keeps it.");
        }
        if (selection.kind() != SelectionKind.IDS) {
            notes.add("Only messages timestamped at or before %s are selected, so messages produced during the run"
                            .formatted(run.getT0())
                    + " stay; a message whose producer's clock runs ahead is left out too.");
        }
        long cap = settings.intValue(BrokerSettings.BULK_CAP);
        return views.toView(
                run,
                new TransferEnd(
                        run.getSourceClusterId(),
                        run.getSourceNodeId(),
                        run.getSourceNodeName(),
                        ids.subscription(run.getSourceClusterId(), run.getSourceQueue()),
                        ids.destination(run.getSourceClusterId(), run.getSourceAddress())),
                new TransferEnd(
                        run.getTargetClusterId(),
                        run.getTargetNodeId(),
                        run.getTargetNodeName(),
                        ids.subscription(run.getTargetClusterId(), run.getTargetQueue()),
                        ids.destination(run.getTargetClusterId(), run.getTargetAddress())),
                selection,
                findings(run),
                new Derived(
                        notes,
                        held,
                        rate,
                        staged ? RahdarNames.stagingQueue(run.getId()) : null,
                        cap,
                        run.getEstimate() == null || run.getEstimate() > cap,
                        run.getState().resumable(),
                        run.getState().resumable() && staged));
    }
}
