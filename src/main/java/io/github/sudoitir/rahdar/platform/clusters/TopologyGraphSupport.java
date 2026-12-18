package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.openbroker.BrokerException;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyEdge;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyFact;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyGroup;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyMark;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNodeKind;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** What every system's topology source shares: the signature, and the worst of several tones. */
public final class TopologyGraphSupport {

    private static final String VERSION_KEY = "version";
    private static final Pattern VERSION_PART = Pattern.compile("\\d+|\\D+");

    private TopologyGraphSupport() {}

    /**
     * A hash of what changes how the picture looks: node ids, their states and marks, edge ids and tones. Equal means
     * the canvas skips a re-layout, and a scrape publishes only when it moves.
     */
    public static String signature(List<TopologyNode> nodes, List<TopologyEdge> edges) {
        StringBuilder text = new StringBuilder();
        nodes.stream()
                .sorted(Comparator.comparing(TopologyNode::id))
                .forEach(n -> text.append("n|")
                        .append(n.id())
                        .append('|')
                        .append(n.state())
                        .append('|')
                        .append(n.tone().wire())
                        .append('|')
                        .append(n.mark() == null ? "" : n.mark().wire())
                        .append('\n'));
        edges.stream()
                .sorted(Comparator.comparing(TopologyEdge::id))
                .forEach(e -> text.append("e|")
                        .append(e.id())
                        .append('|')
                        .append(e.tone().wire())
                        .append('|')
                        .append(e.broken())
                        .append('\n'));
        try {
            byte[] digest =
                    MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    /**
     * The health strip's tone for a cluster: the worst of what it draws, and never better than warn when the read is
     * not whole, whether what it drew is ok or only unknown. A cluster where fewer nodes answered than are known, where a node is down or has no management URL, or
     * whose read is incomplete is not healthy, however well the nodes that did answer look. A split pair or a quorum
     * without a majority is already danger in the tones given. Nothing drawn at all is unknown.
     *
     * @param tones the tones of the nodes, groups and strip items
     */
    public static TopologyTone stripTone(
            Collection<TopologyTone> tones, List<TopologyNode> nodes, int answered, int total, boolean complete) {
        if (nodes.isEmpty()) {
            return TopologyTone.UNKNOWN;
        }
        TopologyTone worst = worst(tones);
        boolean degraded = answered < total
                || !complete
                || nodes.stream().anyMatch(n -> n.mark() == TopologyMark.DOWN || n.mark() == TopologyMark.UNMANAGED);
        boolean unsure = worst == TopologyTone.OK || worst == TopologyTone.UNKNOWN;
        return degraded && unsure ? TopologyTone.WARN : worst;
    }

    /**
     * Fixed words for why a call to a broker failed, by its status. The exception's own message is never sent to a
     * client: a driver's text can carry the address it called, and an address can carry a credential.
     */
    public static String failureWords(Throwable failure) {
        if (!(failure instanceof BrokerException broker)) {
            return "the read failed";
        }
        return switch (broker.status()) {
            case UNAVAILABLE, ABORTED, CANCELLED -> "the broker could not be reached";
            case DEADLINE_EXCEEDED -> "the broker did not answer in time";
            case PERMISSION_DENIED -> "the broker does not allow the account to read it";
            case UNAUTHENTICATED -> "the broker rejected the account's credentials";
            case NOT_FOUND, UNIMPLEMENTED -> "the broker does not offer this read";
            default -> "the broker refused the read";
        };
    }

    /** The notes without the one that only repeats why the read is incomplete: each fact is stated once. */
    public static List<String> notesWithout(List<String> notes, String reason) {
        return notes.stream().filter(note -> !note.equals(reason)).distinct().toList();
    }

    /**
     * The note that states a rolling upgrade: the distinct versions the nodes that answered report, each with how many
     * nodes report it. Empty when at most one version answers. A node that reports no version is not counted.
     */
    public static Optional<String> mixedVersionsNote(List<TopologyNode> nodes) {
        Map<String, Integer> counts = new TreeMap<>(VERSION_ORDER);
        nodes.forEach(n -> versionOf(n).ifPresent(v -> counts.merge(v, 1, Integer::sum)));
        if (counts.size() < 2) {
            return Optional.empty();
        }
        List<String> parts = new ArrayList<>();
        counts.forEach((version, count) -> parts.add(version + " on " + count + (count == 1 ? " node" : " nodes")));
        return Optional.of("Mixed versions: " + String.join(", ", parts) + ". An upgrade may be in progress.");
    }

    /**
     * The groups, with each one whose own member nodes report more than one version saying so in its words and at least
     * warn in its tone. A group keeps a worse tone it already has.
     */
    public static List<TopologyGroup> withMixedVersions(List<TopologyGroup> groups, List<TopologyNode> nodes) {
        return groups.stream().map(group -> withMixedVersions(group, nodes)).toList();
    }

    private static TopologyGroup withMixedVersions(TopologyGroup group, List<TopologyNode> nodes) {
        List<String> versions = nodes.stream()
                .filter(n -> n.groupIds().contains(group.id()))
                .map(TopologyGraphSupport::versionOf)
                .flatMap(Optional::stream)
                .distinct()
                .sorted(VERSION_ORDER)
                .toList();
        if (versions.size() < 2) {
            return group;
        }
        String joined = versions.size() == 2
                ? versions.get(0) + " and " + versions.get(1)
                : String.join(", ", versions.subList(0, versions.size() - 1)) + " and " + versions.getLast();
        String mixed = "Mixed versions: " + joined;
        String words = group.words() == null || group.words().isBlank() ? mixed : group.words() + " · " + mixed;
        return new TopologyGroup(
                group.id(),
                group.kind(),
                group.label(),
                worst(List.of(group.tone(), TopologyTone.WARN)),
                words,
                group.quorum());
    }

    /**
     * The version a node reported now: nothing for another broker, a node that is down, not reached or not polled (what
     * it last said is stale), or one that reports none.
     */
    private static Optional<String> versionOf(TopologyNode node) {
        if (node.kind() == TopologyNodeKind.EXTERNAL
                || node.mark() == TopologyMark.DOWN
                || node.mark() == TopologyMark.UNMANAGED) {
            return Optional.empty();
        }
        return node.facts().stream()
                .filter(f -> VERSION_KEY.equals(f.key()))
                .findFirst()
                .map(TopologyFact::sort)
                .filter(String.class::isInstance)
                .map(sort -> ((String) sort).trim())
                .filter(v -> !v.isEmpty());
    }

    /** Versions in their natural order: runs of digits by number, the rest as text, so 2.9.0 sorts before 2.43.0. */
    private static final Comparator<String> VERSION_ORDER = (a, b) -> {
        var left = VERSION_PART.matcher(a);
        var right = VERSION_PART.matcher(b);
        while (left.find() && right.find()) {
            String x = left.group();
            String y = right.group();
            boolean numbers = Character.isDigit(x.charAt(0)) && Character.isDigit(y.charAt(0));
            int order = numbers ? new BigInteger(x).compareTo(new BigInteger(y)) : x.compareTo(y);
            if (order != 0) {
                return order;
            }
        }
        return a.compareTo(b);
    };

    /** The most severe tone: danger, then warn, then unknown, then ok. Nothing to judge is unknown, never ok. */
    public static TopologyTone worst(Collection<TopologyTone> tones) {
        if (tones.isEmpty()) {
            return TopologyTone.UNKNOWN;
        }
        for (TopologyTone severe : List.of(TopologyTone.DANGER, TopologyTone.WARN, TopologyTone.UNKNOWN)) {
            if (tones.contains(severe)) {
                return severe;
            }
        }
        return TopologyTone.OK;
    }
}
