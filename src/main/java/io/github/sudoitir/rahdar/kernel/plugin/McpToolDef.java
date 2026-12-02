package io.github.sudoitir.rahdar.kernel.plugin;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The catalogue entry for one MCP tool (ADR-0054). The catalogue is documentation
 * generated into {@code rahdar_help}, the tools resource and the server
 * instructions; every argument is still validated by the tool itself.
 *
 * @param name the tool name, exactly as registered
 * @param summary one line, for the index
 * @param params the detail the schema deliberately leaves out
 * @param access what a plugin tool requires, which Rahdar checks before it runs (ADR-0114); absent
 *     for built-in tools, whose services check their own permissions
 * @param system the broker system the tool exists for (ADR-0207), such as {@code artemis}; absent for a
 *     tool that applies to every system. It is offered only to a caller who can read a cluster of that
 *     system, and a call naming a cluster of another system is a tool error
 */
public record McpToolDef(
        String name,
        Posture posture,
        String summary,
        List<Param> params,
        @JsonInclude(JsonInclude.Include.NON_NULL) Access access,
        @JsonInclude(JsonInclude.Include.NON_NULL) String system) {

    public McpToolDef(String name, Posture posture, String summary, List<Param> params) {
        this(name, posture, summary, params, null, null);
    }

    /** This tool as one that exists for the clusters of {@code systemId} only. */
    public McpToolDef forSystem(String systemId) {
        return new McpToolDef(name, posture, summary, params, access, systemId);
    }

    /**
     * @param permission the permission action the caller needs
     * @param scope {@code resource} when it is checked on the subscription or destination the tool's
     *     {@code resourceArg} names, on the tool's {@code clusterId}; {@code cluster} when it is checked
     *     on that cluster; {@code global} otherwise
     * @param resourceArg a {@code resource} tool's argument holding the subscription or destination name
     * @param resourceType {@code subscription} or {@code destination}
     * @param clusters for a tool that names several clusters, what it needs on each (ADR-0237); then
     *     {@code permission} and {@code scope} are absent
     */
    public record Access(
            @JsonInclude(JsonInclude.Include.NON_NULL) String permission,
            @JsonInclude(JsonInclude.Include.NON_NULL) String scope,
            @JsonInclude(JsonInclude.Include.NON_NULL) String resourceArg,
            @JsonInclude(JsonInclude.Include.NON_NULL) String resourceType,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<ClusterAccess> clusters) {}

    /**
     * What a tool that names several clusters needs on the clusters in one of its arguments.
     *
     * @param arg the argument holding a cluster id, or an array of them
     * @param permission the permission needed on each of those clusters
     * @param resourceArg the argument holding the queue or address the permission is needed on, if any
     * @param resourceType {@code subscription} or {@code destination}, with {@code resourceArg}
     */
    public record ClusterAccess(
            String arg,
            String permission,
            @JsonInclude(JsonInclude.Include.NON_NULL) String resourceArg,
            @JsonInclude(JsonInclude.Include.NON_NULL) String resourceType) {}

    /** The {@code dryRun} note every mutating tool shares. */
    public static final String DRY_RUN = "Defaults to true. A dry run reports the affected count and changes nothing.";

    /** The {@code confirm} note every destructive tool shares. */
    public static final String CONFIRM =
            "Required to turn dryRun off on a destructive operation, and must equal the subject's name. "
                    + "This gate exists because the caller is a model: it stops an inferred or hallucinated "
                    + "name from becoming a real destruction.";

    /** The {@code override} note every bulk-capped tool shares. */
    public static final String OVERRIDE =
            "A separate gate from confirm: it answers \"this many messages really is intended\", against the "
                    + "server's bulk cap. Defaults to false and is never satisfied by confirm.";

    /** Whether a tool reads or changes something — the axis tools may not be grouped across. */
    public enum Posture {
        READ,
        MUTATE
    }

    /**
     * @param values the values it accepts, when it is a discriminator
     * @param shape the JSON body shape, when it takes one
     * @param note anything a model gets wrong without being told
     */
    public record Param(String name, List<String> values, String shape, String note) {

        public static Param values(String name, List<String> values, String note) {
            return new Param(name, values, null, note);
        }

        /** A discriminator whose accepted values are an enum's constants, lower-cased. */
        public static Param enumValues(String name, Enum<?>[] values, String note) {
            return values(
                    name,
                    Arrays.stream(values)
                            .map(v -> v.name().toLowerCase(Locale.ROOT))
                            .toList(),
                    note);
        }

        public static Param shape(String name, String shape, String note) {
            return new Param(name, null, shape, note);
        }

        public static Param note(String name, String note) {
            return new Param(name, null, null, note);
        }
    }
}
