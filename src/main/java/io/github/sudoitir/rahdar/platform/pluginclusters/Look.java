package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.platform.pluginclusters.ClusterStatus.Fact;
import java.util.Objects;

/** One look at a cluster. What a service says about itself is cut to what can be kept and shown. */
final class Look {

    private static final int MAX_FACTS = 50;
    private static final int MAX_TEXT = 500;

    private Look() {}

    @SuppressWarnings("unchecked") // the client is what this code's own open returned
    static <C> ClusterStatus at(PluginClusterKind<C> code, Object client, ClusterAccess access) throws Exception {
        ClusterStatus status = Objects.requireNonNull(code.status((C) client, access), "The plugin gave no status.");
        return new ClusterStatus(
                Objects.requireNonNull(status.health(), "The plugin gave no health."),
                clip(status.cause()),
                clip(status.version()),
                status.facts().stream()
                        .limit(MAX_FACTS)
                        .map(f -> new Fact(clip(f.label()), clip(f.value())))
                        .toList());
    }

    @SuppressWarnings("unchecked") // as above
    static <C> String identity(PluginClusterKind<C> code, Object client, ClusterAccess access) throws Exception {
        String identity = code.identity((C) client, access);
        return identity == null || identity.isBlank() ? null : clip(identity);
    }

    static String clip(String text) {
        if (text == null) {
            return null;
        }
        String clean = text.replace('\0', ' '); // which PostgreSQL does not store
        return clean.length() <= MAX_TEXT ? clean : clean.substring(0, MAX_TEXT) + "…";
    }
}
