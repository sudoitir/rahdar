package io.github.sudoitir.rahdar.platform.pluginclusters;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.List;
import java.util.stream.Stream;
import lombok.EqualsAndHashCode;
import lombok.ToString;

/**
 * What a look at a cluster found: {@code ClusterStatus.ok("4.2").with("Region", "eu-west")}. Everything in it may be shown to
 * who may see the cluster, so it holds no secret. A service that does not answer has no status: throw instead.
 */
@PluginApi
@EqualsAndHashCode
@ToString
public final class ClusterStatus {

    /** More may be added, so a {@code switch} over it needs a default. */
    @PluginApi
    public enum Health {
        OK,
        /** It works, and something needs attention. */
        DEGRADED,
        /** It answers, and does not do its work. */
        CRITICAL,
        /** It does not answer. Rahdar says so itself when the look fails. */
        UNREACHABLE
    }

    /** Something worth knowing about the cluster. Read it; {@link ClusterStatus#with} makes one. */
    @PluginApi
    public record Fact(String label, String value) {}

    private final Health health;
    private final String cause;
    private final String version;
    private final List<Fact> facts;

    ClusterStatus(Health health, String cause, String version, List<Fact> facts) {
        this.health = health;
        this.cause = cause;
        this.version = version;
        this.facts = List.copyOf(facts);
    }

    /** @param version the version the service says it is, or null */
    public static ClusterStatus ok(String version) {
        return new ClusterStatus(Health.OK, null, version, List.of());
    }

    /** @param cause what needs attention, in one sentence */
    public static ClusterStatus degraded(String cause, String version) {
        return new ClusterStatus(Health.DEGRADED, cause, version, List.of());
    }

    /** @param cause what it does not do, in one sentence */
    public static ClusterStatus critical(String cause, String version) {
        return new ClusterStatus(Health.CRITICAL, cause, version, List.of());
    }

    static ClusterStatus unreachable(String cause) {
        return new ClusterStatus(Health.UNREACHABLE, cause, null, List.of());
    }

    /** With one more fact, shown after the others. */
    public ClusterStatus with(String label, Object value) {
        return new ClusterStatus(
                health,
                cause,
                version,
                Stream.concat(facts.stream(), Stream.of(new Fact(label, String.valueOf(value))))
                        .toList());
    }

    public Health health() {
        return health;
    }

    /** Why it is not {@link Health#OK}, in one sentence, or null. */
    public String cause() {
        return cause;
    }

    /** The version the service says it is, or null. */
    public String version() {
        return version;
    }

    public List<Fact> facts() {
        return facts;
    }
}
