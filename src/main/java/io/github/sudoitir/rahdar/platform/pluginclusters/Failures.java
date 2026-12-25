package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.platform.outbound.OutboundException;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import java.util.concurrent.TimeoutException;

/** What a failure to reach a cluster means. */
final class Failures {

    private static final int DEEPEST = 20;

    private Failures() {}

    /** What may be shown of it. A message of the plugin's own may hold anything, so it is not repeated. */
    static String shown(Throwable e) {
        OutboundException known = outbound(e);
        if (known != null) {
            return known.getMessage();
        }
        return switch (e) {
            case PluginClusterUnavailableException unavailable -> unavailable.getMessage();
            case TimeoutException _ -> "It did not answer in time.";
            default -> "The plugin could not reach it (" + e.getClass().getSimpleName() + ").";
        };
    }

    /** One of a few names, for a program. */
    static String reason(Throwable e) {
        OutboundException known = outbound(e);
        if (known != null) {
            return known.reason().name();
        }
        return e instanceof TimeoutException ? Reason.TIMEOUT.name() : "FAILED";
    }

    /** Whether the service refused the sign-in, so that asking on could lock the account. */
    static boolean rejected(Throwable e) {
        OutboundException known = outbound(e);
        return known != null && known.reason() == Reason.CREDENTIALS_REJECTED;
    }

    private static OutboundException outbound(Throwable e) {
        Throwable at = e;
        for (int i = 0; at != null && i < DEEPEST; i++) {
            if (at instanceof OutboundException known) {
                return known;
            }
            at = at.getCause();
        }
        return null;
    }
}
