package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Access;
import io.github.sudoitir.rahdar.kernel.plugin.ClusterFeatureDef.Requirement;
import io.github.sudoitir.rahdar.platform.broker.BrokerVersion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Evaluates the features modules declare against what is known of one cluster (ADR-0258). A pure function of its
 * inputs: it reads no broker and no database, so every rule is a unit test.
 *
 * <p>A feature is {@link FeatureState#NOT_APPLICABLE} when its system or a kind of resource does not exist on the cluster's
 * system, {@link FeatureState#UNAVAILABLE} when a requirement is known to be unmet, {@link FeatureState#UNKNOWN} when one is not
 * known yet, and {@link FeatureState#AVAILABLE} otherwise. When several requirements fail, the first in declaration order
 * speaks, so the order is the order of fixes. A feature that changes the broker also needs the connection account to
 * be allowed to ({@code management.write}).
 *
 * <p>{@link FeatureState#REFUSED} is not unavailable: the cluster can do it, and the broker does not let Rahdar's account
 * (ADR-0291). The feature stays offered with the reason, as a missing permission does. What the cluster cannot do at all
 * speaks first, since a grant would not help.
 */
public final class FeatureLedger {

    public static final String MANAGEMENT_WRITE = "management.write";

    /** The cause of a gap that the broker's refusal of the connection's account makes. */
    public static final String ACCOUNT = "account";

    public enum FeatureState {
        AVAILABLE,
        UNAVAILABLE,
        /** The cluster can do it, and the broker refuses it to the account Rahdar connects with. */
        REFUSED,
        UNKNOWN,
        NOT_APPLICABLE
    }

    /** What kind of change turns an unavailable feature on. */
    public enum RemedyKind {
        VERSION,
        CONFIGURATION,
        BROKER_PLUGIN,
        CREDENTIALS,
        PLUGIN
    }

    /** What to do to turn a feature on. */
    public record Remedy(
            RemedyKind kind, String text, String snippet, String mediaType, String targetVersion, String cause) {

        /** A remedy with no cause of its own. */
        public Remedy(RemedyKind kind, String text, String snippet, String mediaType, String targetVersion) {
            this(kind, text, snippet, mediaType, targetVersion, null);
        }
    }

    /** One node's release against a feature that needs a release. */
    public record NodeSupport(UUID nodeId, String name, String version, boolean supported, boolean unknown) {}

    /** One capability the driver or the probe assessed. */
    public record CapabilityFact(FeatureState state, String reason, Remedy remedy) {}

    /** One node, as far as the ledger needs it. */
    public record NodeFact(UUID id, String name, String version, boolean takesCommands) {}

    /**
     * What is known of one cluster.
     *
     * @param kindsKnown false until the cluster's resource kinds have been read
     * @param systemNames the installed systems' names for messages to people, by system id; an id it does not know is
     *     said as it is
     * @param refusals the features a write of which the broker refused the account, by feature id
     */
    public record Facts(
            String systemId,
            String systemName,
            boolean kindsKnown,
            Set<String> resourceClasses,
            Set<String> kindVerbs,
            Set<String> extensions,
            Map<String, CapabilityFact> capabilities,
            List<NodeFact> nodes,
            UnaryOperator<String> systemNames,
            Map<String, CapabilityFact> refusals) {

        /** Facts that say another system by its id, for a caller with no names and no refusals to give. */
        public Facts(
                String systemId,
                String systemName,
                boolean kindsKnown,
                Set<String> resourceClasses,
                Set<String> kindVerbs,
                Set<String> extensions,
                Map<String, CapabilityFact> capabilities,
                List<NodeFact> nodes) {
            this(
                    systemId,
                    systemName,
                    kindsKnown,
                    resourceClasses,
                    kindVerbs,
                    extensions,
                    capabilities,
                    nodes,
                    UnaryOperator.identity(),
                    Map.of());
        }

        public Facts {
            resourceClasses = Set.copyOf(resourceClasses);
            kindVerbs = Set.copyOf(kindVerbs);
            extensions = Set.copyOf(extensions);
            capabilities = Map.copyOf(capabilities);
            nodes = List.copyOf(nodes);
            refusals = Map.copyOf(refusals);
        }
    }

    /** One feature's verdict for one cluster. */
    public record Entry(
            String id,
            String label,
            String group,
            Access access,
            FeatureState state,
            String reason,
            Remedy remedy,
            List<NodeSupport> nodes) {

        public boolean visible() {
            return state != FeatureState.UNAVAILABLE && state != FeatureState.NOT_APPLICABLE;
        }
    }

    /**
     * The state of an unmet requirement: refused only when it was established that the broker refuses the account, which
     * its cause says. The kind of remedy is no evidence: a broker that does not answer has one too.
     */
    static FeatureState refusedByAccount(FeatureState state, Remedy remedy) {
        return state == FeatureState.UNAVAILABLE && remedy != null && ACCOUNT.equals(remedy.cause())
                ? FeatureState.REFUSED
                : state;
    }

    private record Verdict(FeatureState state, String reason, Remedy remedy, List<NodeSupport> nodes) {

        static Verdict available() {
            return new Verdict(FeatureState.AVAILABLE, "", null, List.of());
        }
    }

    private FeatureLedger() {}

    /** Every definition against the facts, in the order given. */
    public static List<Entry> evaluate(List<ClusterFeatureDef> defs, Facts facts) {
        List<Entry> out = new ArrayList<>();
        for (ClusterFeatureDef def : defs) {
            out.add(entry(def, facts));
        }
        return out;
    }

    static Entry entry(ClusterFeatureDef def, Facts facts) {
        List<Requirement> all = new ArrayList<>(def.requires());
        if (def.access() == Access.WRITE) {
            all.add(new Requirement.HasCapability(MANAGEMENT_WRITE));
        }
        Verdict result = Verdict.available();
        String note = "";
        List<NodeSupport> nodes = List.of();
        Verdict firstUnavailable = null;
        Verdict firstRefused = null;
        Verdict firstUnknown = null;
        Verdict notApplicable = null;
        for (Requirement r : all) {
            Verdict v = check(r, def.access(), facts);
            if (!v.nodes().isEmpty()) {
                nodes = v.nodes();
            }
            if (v.state() == FeatureState.AVAILABLE && !v.reason().isEmpty()) {
                note = v.reason();
            }
            switch (v.state()) {
                case NOT_APPLICABLE -> notApplicable = notApplicable == null ? v : notApplicable;
                case UNAVAILABLE -> firstUnavailable = firstUnavailable == null ? v : firstUnavailable;
                case REFUSED -> firstRefused = firstRefused == null ? v : firstRefused;
                case UNKNOWN -> firstUnknown = firstUnknown == null ? v : firstUnknown;
                case AVAILABLE -> {}
            }
        }
        CapabilityFact refusal = facts.refusals().get(def.id());
        if (firstRefused == null && refusal != null) {
            firstRefused = new Verdict(refusal.state(), refusal.reason(), refusal.remedy(), List.of());
        }
        if (notApplicable != null) {
            result = notApplicable;
        } else if (firstUnavailable != null) {
            result = firstUnavailable;
        } else if (firstRefused != null) {
            result = firstRefused;
        } else if (firstUnknown != null) {
            result = firstUnknown;
        } else {
            result = new Verdict(FeatureState.AVAILABLE, note, null, List.of());
        }
        return new Entry(
                def.id(),
                def.label(),
                def.group(),
                def.access(),
                result.state(),
                result.reason(),
                result.remedy(),
                result.nodes().isEmpty() ? nodes : result.nodes());
    }

    private static Verdict check(Requirement r, Access access, Facts facts) {
        return switch (r) {
            case Requirement.OnSystem s ->
                s.system().equals(facts.systemId())
                        ? Verdict.available()
                        : notApplicable("This belongs to " + facts.systemNames().apply(s.system())
                                + ". This cluster runs " + facts.systemName() + ".");
            case Requirement.HasResourceClass c -> resourceClass(c, facts);
            case Requirement.HasKindVerb v -> kindVerb(v, facts);
            case Requirement.HasCapability c -> capability(c, facts);
            case Requirement.MinVersion m -> minVersion(m, access, facts);
            case Requirement.HasExtension e ->
                facts.extensions().contains(e.name())
                        ? Verdict.available()
                        : notApplicable(facts.systemName() + " does not declare " + e.name() + ".");
            case Requirement.AnyOf any -> anyOf(any, access, facts);
        };
    }

    private static Verdict resourceClass(Requirement.HasResourceClass c, Facts facts) {
        if (!facts.kindsKnown()) {
            return new Verdict(
                    FeatureState.UNKNOWN, "Rahdar has not read this cluster's resource kinds yet.", null, List.of());
        }
        return facts.resourceClasses().contains(c.resourceClass())
                ? Verdict.available()
                : notApplicable(
                        facts.systemName() + " has no " + c.resourceClass().toLowerCase(Locale.ROOT) + ".");
    }

    private static Verdict kindVerb(Requirement.HasKindVerb v, Facts facts) {
        if (!facts.kindsKnown()) {
            return new Verdict(
                    FeatureState.UNKNOWN, "Rahdar has not read this cluster's resource kinds yet.", null, List.of());
        }
        return facts.kindVerbs().contains(v.verb())
                ? Verdict.available()
                : notApplicable(facts.systemName() + " cannot " + v.verb().replace('-', ' ') + ".");
    }

    private static Verdict capability(Requirement.HasCapability c, Facts facts) {
        CapabilityFact fact = facts.capabilities().get(c.id());
        if (fact == null) {
            return new Verdict(FeatureState.UNKNOWN, "Not assessed yet.", null, List.of());
        }
        return switch (fact.state()) {
            case AVAILABLE -> Verdict.available();
            default ->
                new Verdict(refusedByAccount(fact.state(), fact.remedy()), fact.reason(), fact.remedy(), List.of());
        };
    }

    private static Verdict minVersion(Requirement.MinVersion m, Access access, Facts facts) {
        if (!m.system().equals(facts.systemId())) {
            return notApplicable("This belongs to " + facts.systemNames().apply(m.system()) + ". This cluster runs "
                    + facts.systemName() + ".");
        }
        Optional<BrokerVersion> needed = BrokerVersion.parse(m.version());
        List<NodeFact> targets = commandTargets(facts.nodes());
        List<NodeSupport> support = new ArrayList<>();
        for (NodeFact n : facts.nodes()) {
            Optional<BrokerVersion> has = BrokerVersion.parse(n.version());
            boolean unknown = has.isEmpty() || needed.isEmpty();
            boolean ok = !unknown && has.get().atLeast(needed.get());
            support.add(new NodeSupport(n.id(), n.name(), n.version(), ok, unknown));
        }
        List<NodeSupport> relevant = support.stream()
                .filter(s -> access == Access.READ || targets.stream().anyMatch(t -> t.id().equals(s.nodeId())))
                .toList();
        List<NodeSupport> behind =
                relevant.stream().filter(s -> !s.supported() && !s.unknown()).toList();
        List<NodeSupport> unknown =
                relevant.stream().filter(NodeSupport::unknown).toList();
        Remedy remedy = new Remedy(
                RemedyKind.VERSION,
                "Upgrade " + (access == Access.WRITE ? "every node" : "the nodes listed") + " to " + m.system() + " "
                        + m.version() + " or later.",
                null,
                null,
                m.version());
        if (relevant.isEmpty() || relevant.stream().allMatch(NodeSupport::unknown)) {
            return new Verdict(FeatureState.UNKNOWN, "No node has reported its release yet.", null, support);
        }
        if (access == Access.WRITE) {
            if (!behind.isEmpty()) {
                return new Verdict(
                        FeatureState.UNAVAILABLE,
                        "Needs " + m.system() + " " + m.version() + " on every node. Still behind: " + names(behind)
                                + ".",
                        remedy,
                        support);
            }
            return unknown.isEmpty()
                    ? new Verdict(FeatureState.AVAILABLE, "", null, support)
                    : new Verdict(FeatureState.UNKNOWN, "Not every node has reported its release.", null, support);
        }
        // A read needs one node that has it; the others are listed.
        boolean any = relevant.stream().anyMatch(NodeSupport::supported);
        if (any) {
            return new Verdict(
                    FeatureState.AVAILABLE,
                    behind.isEmpty() ? "" : "Not reported by " + names(behind) + ".",
                    null,
                    support);
        }
        return new Verdict(
                FeatureState.UNAVAILABLE,
                "Needs " + m.system() + " " + m.version() + ". This cluster runs " + names(behind) + ".",
                remedy,
                support);
    }

    /** The nodes that take commands: the active ones, or every node when none is active. */
    static List<NodeFact> commandTargets(List<NodeFact> nodes) {
        List<NodeFact> active = nodes.stream().filter(NodeFact::takesCommands).toList();
        return active.isEmpty() ? nodes : active;
    }

    private static String names(List<NodeSupport> nodes) {
        List<String> out = new ArrayList<>();
        for (NodeSupport n : nodes) {
            out.add(n.name() + (n.version() == null ? "" : " (" + n.version() + ")"));
        }
        return String.join(", ", out);
    }

    private static Verdict anyOf(Requirement.AnyOf any, Access access, Facts facts) {
        Verdict firstUnavailable = null;
        Verdict firstRefused = null;
        Verdict firstUnknown = null;
        Verdict notApplicable = null;
        for (Requirement r : any.any()) {
            Verdict v = check(r, access, facts);
            switch (v.state()) {
                case AVAILABLE -> {
                    return v;
                }
                case UNAVAILABLE -> firstUnavailable = firstUnavailable == null ? v : firstUnavailable;
                case REFUSED -> firstRefused = firstRefused == null ? v : firstRefused;
                case UNKNOWN -> firstUnknown = firstUnknown == null ? v : firstUnknown;
                case NOT_APPLICABLE -> notApplicable = notApplicable == null ? v : notApplicable;
            }
        }
        if (firstUnknown != null) {
            return firstUnknown;
        }
        if (firstRefused != null) {
            return firstRefused;
        }
        if (firstUnavailable != null) {
            return firstUnavailable;
        }
        return notApplicable != null ? notApplicable : Verdict.available();
    }

    private static Verdict notApplicable(String reason) {
        return new Verdict(FeatureState.NOT_APPLICABLE, reason, null, List.of());
    }
}
