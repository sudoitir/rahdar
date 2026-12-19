package io.github.sudoitir.rahdar.feature.sql;

import io.github.sudoitir.rahdar.kernel.core.BoundedFanOut.Token;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/**
 * The searches this replica is running, so the one who started a search can stop it. A search belongs to the replica
 * that redeemed its ticket, so a stop that reaches another replica finds nothing and says so.
 */
@Component
public class RunningSearches {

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

    public int count() {
        return running.size();
    }
}
