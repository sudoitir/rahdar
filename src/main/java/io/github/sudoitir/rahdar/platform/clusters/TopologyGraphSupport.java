package io.github.sudoitir.rahdar.platform.clusters;

import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyEdge;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyNode;
import io.github.sudoitir.rahdar.platform.clusters.web.TopologyGraphView.TopologyTone;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

/** What every system's topology source shares: the signature, and the worst of several tones. */
public final class TopologyGraphSupport {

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
