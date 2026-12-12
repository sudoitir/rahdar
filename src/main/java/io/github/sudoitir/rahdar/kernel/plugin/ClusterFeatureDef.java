package io.github.sudoitir.rahdar.kernel.plugin;

import java.util.List;

/**
 * One thing a cluster may or may not be able to do, declared by the module whose screens or actions need it (ADR-0258).
 * The platform assesses every declared feature against each cluster into one ledger; the console offers a feature
 * only where the ledger says the cluster can do it.
 *
 * <p>Requirements are plain strings so the kernel names no platform or driver type. All of them must hold.
 *
 * @param id dotted id, such as {@code kafka.schemas}; the console names it in navigation and slot contributions
 * @param label what the feature is, as an operator reads it
 * @param group the navigation group the feature belongs to, so Supported features lists it where the sidebar would
 * @param access {@link Access#WRITE} when it changes the broker through its management channel: it then also needs the
 *     connection account to be allowed to. Sending and copying messages use the data plane and are {@link Access#READ}
 *     with their own capability
 * @param requires what the cluster must have
 */
public record ClusterFeatureDef(String id, String label, String group, Access access, List<Requirement> requires) {

    public enum Access {
        READ,
        WRITE
    }

    /** What a cluster must have for a feature. */
    public sealed interface Requirement {

        /** The cluster runs this system. */
        record OnSystem(String system) implements Requirement {}

        /** One of the system's kinds plays this resource class (such as {@code CONNECTION}). */
        record HasResourceClass(String resourceClass) implements Requirement {}

        /** One of the system's kinds supports this verb (such as {@code purge}). */
        record HasKindVerb(String verb) implements Requirement {}

        /** The driver or the probe reports this capability (such as {@code kafka.schema-registry}) as available. */
        record HasCapability(String id) implements Requirement {}

        /** Every node that takes the feature's commands runs at least this release of the system. */
        record MinVersion(String system, String version) implements Requirement {}

        /** The system declares this extension, such as {@code dead-letters}. */
        record HasExtension(String name) implements Requirement {}

        /** At least one of these holds. */
        record AnyOf(List<Requirement> any) implements Requirement {
            public AnyOf {
                any = List.copyOf(any);
            }
        }
    }

    public ClusterFeatureDef {
        if (!isFeatureId(id)) {
            throw new IllegalArgumentException("A cluster feature id is dotted lower-case: " + id);
        }
        requires = List.copyOf(requires == null ? List.of() : requires);
    }

    /** Lower-case words of letters and digits, the first starting with a letter, joined by single dots or hyphens. */
    static boolean isFeatureId(String id) {
        if (id == null || id.isEmpty() || !Character.isLowerCase(id.charAt(0)) || id.charAt(0) > 'z') {
            return false;
        }
        boolean wordStart = false;
        for (int i = 0; i < id.length(); i++) {
            char c = id.charAt(i);
            if (c == '.' || c == '-') {
                if (wordStart) {
                    return false;
                }
                wordStart = true;
            } else if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                wordStart = false;
            } else {
                return false;
            }
        }
        return !wordStart;
    }

    public static Requirement onSystem(String system) {
        return new Requirement.OnSystem(system);
    }

    public static Requirement resourceClass(String resourceClass) {
        return new Requirement.HasResourceClass(resourceClass);
    }

    public static Requirement verb(String verb) {
        return new Requirement.HasKindVerb(verb);
    }

    public static Requirement capability(String id) {
        return new Requirement.HasCapability(id);
    }

    public static Requirement extension(String name) {
        return new Requirement.HasExtension(name);
    }

    public static Requirement anyOf(Requirement... any) {
        return new Requirement.AnyOf(List.of(any));
    }

    /** A feature that only reads, or that changes data through the data plane (sending, copying). */
    public static ClusterFeatureDef read(String id, String label, String group, Requirement... requires) {
        return new ClusterFeatureDef(id, label, group, Access.READ, List.of(requires));
    }

    /** A feature that changes the broker. */
    public static ClusterFeatureDef write(String id, String label, String group, Requirement... requires) {
        return new ClusterFeatureDef(id, label, group, Access.WRITE, List.of(requires));
    }
}
