package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Token;
import io.github.sudoitir.rahdar.kernel.replica.RahdarBus;
import io.github.sudoitir.rahdar.kernel.replica.ReplicaSignal;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * The searches this replica is running, so the one who started a search can stop it. A search belongs to the replica
 * that redeemed its ticket, so a stop that reaches another replica is passed on over the replica bus: the replica that
 * holds the search stops it, and one that holds nothing ignores the signal.
 */
@Component
@RequiredArgsConstructor
public class RunningSearches {

    /** The signal kind a stop travels as; the key is the query id, a colon, and the owner. */
    static final String STOP_SIGNAL = "sql-stop";

    private final RahdarBus bus;

    private record Running(String owner, Token token, Runnable onStop) {}

    private final Map<UUID, Running> running = new ConcurrentHashMap<>();

    /** {@code onStop} runs when the owner stops the search, after its token is raised. */
    public void register(UUID queryId, String owner, Token token, Runnable onStop) {
        running.put(queryId, new Running(owner, token, onStop));
    }

    public void finished(UUID queryId) {
        running.remove(queryId);
    }

    /** Stops the search when it is the caller's and still running; false for anything else, alike. */
    public boolean stop(UUID queryId, String owner) {
        Running found = running.get(queryId);
        if (found == null || !found.owner().equals(owner)) {
            return false;
        }
        found.token().cancel();
        found.onStop().run();
        return true;
    }

    /**
     * Stops the caller's search wherever it runs: here at once, or on another replica by signal. True when the stop
     * was sent, which says nothing of whether a search was still running to receive it.
     */
    public boolean stopAnywhere(UUID queryId, String owner) {
        if (!stop(queryId, owner)) {
            bus.publish(new ReplicaSignal(STOP_SIGNAL, queryId + ":" + owner));
        }
        return true;
    }

    /** A stop that another replica was asked to carry out; only the search's owner can have sent one that matches. */
    @EventListener(condition = "#signal.kind() == 'sql-stop'")
    void onStopSignal(ReplicaSignal signal) {
        int colon = signal.key().indexOf(':');
        if (colon > 0) {
            try {
                stop(
                        UUID.fromString(signal.key().substring(0, colon)),
                        signal.key().substring(colon + 1));
            } catch (IllegalArgumentException _) {
                // Not a query id: nothing here to stop.
            }
        }
    }

    public int count() {
        return running.size();
    }
}
