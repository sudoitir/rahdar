package io.github.sudoitir.rahdar.feature.setupreview;

import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.FindingKey;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingEntity;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupFindingRepository;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupReviewEntity;
import io.github.sudoitir.rahdar.feature.setupreview.internal.persistence.SetupReviewRepository;
import io.github.sudoitir.rahdar.platform.clusters.SetupChecks;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding;
import io.github.sudoitir.rahdar.platform.clusters.SetupFinding.Evidence;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * Writes one review's result in its own transaction, after the broker reads (ADR-0015: network
 * calls never share a transaction with persistence).
 *
 * <p>Findings are replaced only for the subjects the run evaluated. A finding about a node that did
 * not answer keeps its last rendering and its {@code lastSeenAt}, which is what marks it stale; a
 * finding about a node that is no longer registered is removed, since nothing can ever re-check it.
 */
@Component
@RequiredArgsConstructor
class SetupReviewStore {

    private final SetupReviewRepository reviews;
    private final SetupFindingRepository findings;
    private final ObjectMapper mapper;

    @Transactional
    public void persist(UUID clusterId, SetupChecks.Reviewed result, Instant now, long durationMs) {
        List<SetupChecks.Node> reads = result.nodes();
        Map<FindingKey, SetupFindingEntity> existing = new HashMap<>();
        for (SetupFindingEntity row : findings.findByClusterId(clusterId)) {
            existing.put(new FindingKey(clusterId, row.getCode(), row.getSubject()), row);
        }
        for (SetupFinding f : result.findings()) {
            FindingKey key = new FindingKey(clusterId, f.code(), f.subject());
            SetupFindingEntity row = existing.remove(key);
            SetupFinding seen = f;
            if (row == null) {
                row = new SetupFindingEntity(clusterId, f.code(), f.subject(), now);
            } else {
                seen = withUnread(f, row, result.unread());
            }
            row.seen(f.severity().name(), f.category().name(), mapper.writeValueAsString(seen), now);
            findings.save(row);
        }
        Set<String> registered = reads.stream().map(SetupChecks.Node::subject).collect(Collectors.toSet());
        for (SetupFindingEntity row : existing.values()) {
            boolean fixed = result.evaluated().contains(row.getSubject())
                    && !result.skipped().contains(row.getCode())
                    && !namesUnread(row, result.unread());
            boolean gone = row.getSubject().startsWith("node:") && !registered.contains(row.getSubject());
            if (fixed || gone) {
                findings.delete(row);
            }
        }

        List<Map<String, Object>> nodes = new ArrayList<>();
        for (SetupChecks.Node n : reads) {
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("nodeId", n.id().toString());
            node.put("nodeName", n.name());
            node.put("live", n.live());
            node.put("reviewed", n.reviewed());
            node.put("reason", n.unread());
            nodes.add(node);
        }
        SetupReviewEntity review = reviews.findById(clusterId).orElseGet(() -> new SetupReviewEntity(clusterId));
        review.recordReview(
                now,
                durationMs,
                reads.size(),
                (int) reads.stream().filter(SetupChecks.Node::reviewed).count(),
                mapper.writeValueAsString(nodes),
                mapper.writeValueAsString(result.notAssessed()),
                result.clusterEvaluated());
        reviews.save(review);
    }

    private boolean namesUnread(SetupFindingEntity row, Set<String> unread) {
        return !unread.isEmpty() && evidence(row).stream().anyMatch(e -> isUnread(e, unread));
    }

    /**
     * The finding with what was known of the places that cannot be read now. Without it a finding on two nodes would end
     * when one is repaired while the other is down with the same mistake.
     */
    private SetupFinding withUnread(SetupFinding found, SetupFindingEntity earlier, Set<String> unread) {
        if (unread.isEmpty()) {
            return found;
        }
        List<Evidence> evidence = new ArrayList<>(found.evidence());
        evidence(earlier).stream()
                .filter(e -> isUnread(e, unread) && !evidence.contains(e))
                .forEach(evidence::add);
        return new SetupFinding(
                found.code(),
                found.category(),
                found.severity(),
                found.subject(),
                found.title(),
                found.impact(),
                evidence,
                found.recommendation(),
                found.snippet(),
                found.caveats(),
                found.appliable());
    }

    private List<Evidence> evidence(SetupFindingEntity row) {
        return mapper.readValue(row.getFinding(), SetupFinding.class).evidence();
    }

    /** Whether the evidence is of an unread place or of something in it, as partition {@code orders/3} is in a topic. */
    private static boolean isUnread(Evidence evidence, Set<String> unread) {
        return evidence.node() != null
                && unread.stream()
                        .anyMatch(place ->
                                evidence.node().equals(place) || evidence.node().startsWith(place + "/"));
    }
}
