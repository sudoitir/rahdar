package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureIds;
import io.github.sudoitir.rahdar.platform.broker.BrokerCapabilities;
import io.github.sudoitir.rahdar.platform.broker.BrokerCapabilities.CapabilityAssessment;
import io.github.sudoitir.rahdar.platform.broker.BrokerCapabilities.CapabilityStatus;
import io.github.sudoitir.rahdar.platform.broker.BrokerXmlSnippets;
import io.github.sudoitir.rahdar.platform.broker.NodeEndpoint;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.CapabilityFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Facts;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.FeatureState;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.NodeFact;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.Remedy;
import io.github.sudoitir.rahdar.platform.clusters.FeatureLedger.RemedyKind;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.AccessFinding;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.KindView;
import io.github.sudoitir.rahdar.platform.clusters.web.ClusterViews.NodeReach;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Gathers what the feature ledger is evaluated from (ADR-0258). A live read may ask the broker, so only the replica
 * that owns the cluster, never a page view, calls it; a quiet read answers from what is stored and cached.
 */
@Component
@RequiredArgsConstructor
class FeatureFactsReader {

    /** The facts, and whether the broker answered; when it did not, the facts that need it are not to be trusted. */
    record Read(Facts facts, boolean reached) {}

    private static final String XML = "application/xml";
    private static final String TEXT = "text/plain";

    /** The cause of a gap that a right of the connection's account closes. */
    static final String ACCOUNT = "account";

    private static final String REFUSED = "The broker refused this for the connection's account.";
    private static final String GRANT =
            "Give the connection's account the right to do this on the broker, then check again.";

    private final ClusterKinds kinds;
    private final SystemRegistration systemRegistration;
    private final CapabilityAssessments assessments;
    private final TopologyDiscovery topology;
    private final WriteEvidence writeEvidence;

    /** The capabilities a management write settles: the write itself and the message actions that are writes. */
    private static final List<String> SETTLED_BY_A_WRITE =
            List.of(FeatureLedger.MANAGEMENT_WRITE, "messages.move", "messages.copy", "messages.delete");

    /**
     * Has the cluster's connection read its brokers again. Only Kafka's connection keeps what its brokers first
     * answered (ADR-0267); the other systems read on every call.
     */
    void rereadBrokers(UUID clusterId) {
        if (ClusterFeatureIds.KAFKA.equals(kinds.systemId(clusterId))) {
            systemRegistration.rereadBrokers(clusterId);
        }
    }

    /** Forgets what the broker refused, so each refused feature is unknown until it is tried again. */
    void forgetRefusals(UUID clusterId) {
        writeEvidence.forgetRefusals(clusterId);
    }

    /** Asks the broker. Never throws for a broker that does not answer. */
    Read live(UUID clusterId) {
        String systemId = kinds.systemId(clusterId);
        List<KindView> kindViews = kinds.kindsOf(clusterId);
        Map<String, CapabilityFact> capabilities = new HashMap<>();
        boolean reached;
        if (systemRegistration.handles(systemId)) {
            Optional<List<AccessFinding>> findings = systemRegistration.probeFindings(clusterId);
            reached = findings.isPresent();
            findings.ifPresent(list -> list.forEach(f -> capabilities.put(f.capability(), fact(f))));
            if (reached) {
                overlayWriteEvidence(clusterId, capabilities);
            }
        } else {
            CapabilityAssessments.Outcome outcome = assessments.outcome(clusterId);
            reached = outcome.failure() == null;
            if (reached) {
                artemis(outcome.capabilities(), capabilities);
            }
        }
        // A system always has kinds; none means they could not be read, which is a broker that did not answer.
        return new Read(
                facts(clusterId, systemId, !kindViews.isEmpty(), kindViews, capabilities),
                reached && !kindViews.isEmpty());
    }

    /**
     * A probe never writes to find out, so it leaves what a write settles unknown. A write Rahdar has made since is
     * the answer, as for Artemis (ADR-0049 D5): it replaces an unknown, never a verdict the probe reached.
     */
    private void overlayWriteEvidence(UUID clusterId, Map<String, CapabilityFact> capabilities) {
        writeEvidence.managementWrite(clusterId).ifPresent(assessment -> {
            for (String id : SETTLED_BY_A_WRITE) {
                CapabilityFact probed = capabilities.get(id);
                if (probed != null && probed.state() == FeatureState.UNKNOWN) {
                    capabilities.put(id, fact(id, assessment));
                }
            }
        });
    }

    /** What is known without a broker: the system, and what was stored. Capabilities that need a probe are absent. */
    Facts quiet(UUID clusterId) {
        // The kinds are stored with the cluster, so they are known without asking the broker.
        List<KindView> kindViews = storedKinds(clusterId);
        return facts(clusterId, kinds.systemId(clusterId), !kindViews.isEmpty(), kindViews, Map.of());
    }

    /**
     * What a check of a connection found, as facts, for a cluster that is not stored: the system, what the account may
     * do and each node's release. The resource kinds are read from a connection the check does not keep, so they are
     * not known and what needs them shows as unknown until the cluster is registered.
     */
    Facts preview(String systemId, List<AccessFinding> access, List<NodeReach> reached) {
        Map<String, CapabilityFact> capabilities = new HashMap<>();
        access.forEach(f -> capabilities.put(f.capability(), fact(f)));
        List<NodeFact> nodes = reached.stream()
                .map(n -> new NodeFact(
                        UUID.nameUUIDFromBytes(("preview:" + n.id()).getBytes(StandardCharsets.UTF_8)),
                        n.id(),
                        n.version() == null ? null : n.version().text(),
                        "OK".equals(n.outcome()) && !"STANDBY".equals(n.serving())))
                .toList();
        return new Facts(
                systemId,
                kinds.systemNameOf(systemId),
                false,
                Set.of(),
                Set.of(),
                kinds.extensionsOfSystem(systemId),
                capabilities,
                nodes,
                kinds::systemNameOf,
                Map.of());
    }

    /** The kinds stored with the cluster; none when they cannot be read, which leaves what needs them unknown. */
    private List<KindView> storedKinds(UUID clusterId) {
        try {
            return kinds.kindsOf(clusterId);
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private Facts facts(
            UUID clusterId,
            String systemId,
            boolean kindsKnown,
            List<KindView> kindViews,
            Map<String, CapabilityFact> capabilities) {
        Set<String> classes = new HashSet<>();
        Set<String> verbs = new HashSet<>();
        for (KindView k : kindViews) {
            classes.add(k.resourceClass());
            verbs.addAll(k.verbs());
        }
        return new Facts(
                systemId,
                kinds.systemName(clusterId),
                kindsKnown,
                classes,
                verbs,
                kinds.extensionsOf(clusterId),
                capabilities,
                nodes(clusterId),
                kinds::systemNameOf,
                refusals(clusterId, systemId, capabilities.get(FeatureLedger.MANAGEMENT_WRITE)));
    }

    /**
     * The features the broker refused the account, with what it said and the grant to give: the system's own for a
     * management write, when it has one.
     */
    private Map<String, CapabilityFact> refusals(UUID clusterId, String systemId, CapabilityFact write) {
        String snippet =
                write == null || write.remedy() == null ? null : write.remedy().snippet();
        if (ClusterFeatureIds.ARTEMIS.equals(systemId)) {
            snippet = BrokerXmlSnippets.MANAGEMENT_SECURITY_SETTING;
        }
        String grant = snippet;
        String mediaType = snippet == null ? null : mediaType(snippet);
        Map<String, CapabilityFact> out = new HashMap<>();
        // The reason is read beside a disabled control, so what the broker said stands with the grant.
        writeEvidence
                .refusals(clusterId)
                .forEach((feature, said) -> out.put(
                        feature,
                        new CapabilityFact(
                                FeatureState.REFUSED,
                                REFUSED,
                                new Remedy(
                                        RemedyKind.CREDENTIALS,
                                        said.isBlank() ? GRANT : GRANT + " The broker said: " + said,
                                        grant,
                                        mediaType,
                                        null,
                                        ACCOUNT))));
        return out;
    }

    private List<NodeFact> nodes(UUID clusterId) {
        try {
            return topology.currentTopology(clusterId).nodes().stream()
                    .flatMap(n -> n.endpoints().stream())
                    .map(FeatureFactsReader::node)
                    .toList();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static NodeFact node(NodeEndpoint e) {
        return new NodeFact(e.id(), e.name(), e.version(), e.active());
    }

    static CapabilityFact fact(AccessFinding f) {
        FeatureState state = !f.applicable() ? FeatureState.NOT_APPLICABLE : state(f.status());
        Remedy remedy = null;
        if (f.remedy() != null) {
            remedy = new Remedy(
                    remedyKind(f.capability(), f.cause()),
                    f.remedy().text(),
                    f.remedy().snippet(),
                    f.remedy().mediaType(),
                    null,
                    f.cause());
        } else if (f.snippet() != null && state != FeatureState.AVAILABLE) {
            remedy = new Remedy(
                    remedyKind(f.capability(), f.cause()),
                    f.reason(),
                    f.snippet(),
                    mediaType(f.snippet()),
                    null,
                    f.cause());
        } else if (f.cause() != null && (state == FeatureState.UNAVAILABLE || modeLacksIt(state, f.cause()))) {
            // A cause with no remedy text still says what kind of gap it is, and a feature the cluster's mode lacks
            // keeps its cause so Supported features can list it apart.
            remedy = new Remedy(remedyKind(f.capability(), f.cause()), "", null, null, null, f.cause());
        } else if (state == FeatureState.UNAVAILABLE && remedyKind(f.capability(), null) == RemedyKind.CREDENTIALS) {
            remedy = new Remedy(RemedyKind.CREDENTIALS, GRANT, null, null, null, ACCOUNT);
        }
        return new CapabilityFact(state, f.reason(), remedy);
    }

    private static boolean modeLacksIt(FeatureState state, String cause) {
        return state == FeatureState.NOT_APPLICABLE && "mode".equals(cause);
    }

    /** The Artemis probe's five assessments, under the ids the drivers of other systems use. */
    private static void artemis(BrokerCapabilities c, Map<String, CapabilityFact> out) {
        out.put("management.read", fact("management.read", c.managementRead()));
        out.put("management.write", fact("management.write", c.managementWrite()));
        out.put("notifications", fact("notifications", c.notifications()));
        CapabilityFact io = fact("messages.browse", c.messageIo());
        out.put("messages.browse", io);
        out.put("messages.send", io);
        out.put("messages.receive", io);
        out.put("slow-consumer-detection", fact("slow-consumer-detection", c.slowConsumerDetection()));
    }

    private static CapabilityFact fact(String id, CapabilityAssessment a) {
        String cause = a.refused() ? ACCOUNT : null;
        Remedy remedy = null;
        if (a.status() != CapabilityStatus.AVAILABLE && a.brokerXmlSnippet() != null) {
            remedy = new Remedy(remedyKind(id, cause), a.reason(), a.brokerXmlSnippet(), XML, null, cause);
        } else if (a.refused()) {
            remedy = new Remedy(RemedyKind.CREDENTIALS, GRANT, null, null, null, cause);
        }
        return new CapabilityFact(state(a.status().name()), a.reason(), remedy);
    }

    private static FeatureState state(String status) {
        return switch (status) {
            case "AVAILABLE" -> FeatureState.AVAILABLE;
            case "UNAVAILABLE" -> FeatureState.UNAVAILABLE;
            default -> FeatureState.UNKNOWN;
        };
    }

    /** What kind of change closes a gap: the account's rights, a plugin on the broker, or a setting. */
    static RemedyKind remedyKind(String capability) {
        return remedyKind(capability, null);
    }

    /** As {@link #remedyKind(String)}, but the driver's own word for the cause wins when it gave one. */
    static RemedyKind remedyKind(String capability, String cause) {
        if (cause != null) {
            switch (cause) {
                case "version" -> {
                    return RemedyKind.VERSION;
                }
                case ACCOUNT -> {
                    return RemedyKind.CREDENTIALS;
                }
                case "mode", "configuration" -> {
                    // A mode is not a kind of its own: the stored ledger is read by the previous release during a
                    // rolling upgrade, which knows no other kinds. The cause travels beside the kind.
                    return RemedyKind.CONFIGURATION;
                }
                default -> {
                    // An unknown word falls through to the capability's own kind.
                }
            }
        }
        if (FeatureLedger.MANAGEMENT_WRITE.equals(capability)) {
            return RemedyKind.CREDENTIALS;
        }
        return capability.startsWith("rabbitmq.") ? RemedyKind.BROKER_PLUGIN : RemedyKind.CONFIGURATION;
    }

    private static String mediaType(String snippet) {
        return snippet.stripLeading().startsWith("<") ? XML : TEXT;
    }
}
