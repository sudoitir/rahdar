package io.github.sudoitir.rahdar.platform.broker;

import io.github.sudoitir.rahdar.kernel.core.ListGap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * What a system's brokers leave out of a list, without saying so, for the connection's account (ADR-0303). Asked in the
 * background by the replica that owns the cluster, every few minutes and after a change, and never by a page view.
 *
 * <p>A gap needs evidence: a refusal, or a named thing that is missing. An empty list is no evidence.
 */
public interface ListVisibility extends SystemExtension {

    /** The list of who reads a destination, which the preview of a destructive change to it names. */
    String READERS = "READERS";

    /**
     * One gap and the lists it applies to: a resource class such as {@code DESTINATION}, a kind id such as
     * {@code kafka.group}, or {@link #READERS}. Stored as JSON.
     *
     * @param node the node that hides it, by its id; null where the cluster answers as one
     */
    record Hidden(List<String> lists, ListGap gap, UUID node) {

        public Hidden(List<String> lists, ListGap gap) {
            this(lists, gap, null);
        }
    }

    /**
     * What the account is not shown.
     *
     * @param hidden empty when it sees everything as far as the brokers can tell
     * @param silent the nodes that serve and could not be asked: what was last found on them stands, and they are asked
     *     again soon
     */
    record Found(List<Hidden> hidden, Set<UUID> silent) {

        public Found(List<Hidden> hidden) {
            this(hidden, Set.of());
        }
    }

    /**
     * Asks the brokers what they leave out.
     *
     * @throws RuntimeException when the brokers did not answer, so nothing can be said and the last answer stands
     */
    Found find(UUID clusterId);
}
