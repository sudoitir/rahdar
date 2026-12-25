package io.github.sudoitir.rahdar.kernel.plugin.internal.validation;

import io.github.sudoitir.rahdar.kernel.plugin.Contract;
import io.github.sudoitir.rahdar.kernel.plugin.internal.descriptor.PluginDescriptor;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/** Whether a plugin and this release understand each other: the version its manifest names, and the code itself. */
public final class ApiCompatibility {

    private ApiCompatibility() {}

    /** What the manifest names that this release does not have, or empty. */
    public static Optional<Violation> versionProblem(PluginDescriptor descriptor) {
        return switch (descriptor.schemaVersion()) {
            case 1 -> firstSchema(descriptor);
            case 2 -> secondSchema(descriptor);
            default ->
                Optional.of(new Violation(
                        "schema-version",
                        "plugin.json has schemaVersion %d; this Rahdar reads 1 and 2."
                                .formatted(descriptor.schemaVersion()),
                        "Set schemaVersion to 2, or upgrade Rahdar."));
        };
    }

    private static Optional<Violation> firstSchema(PluginDescriptor descriptor) {
        if (descriptor.api() != null) {
            return Optional.of(new Violation(
                    "api-version",
                    "plugin.json names an api, which schemaVersion 1 does not have.",
                    "Set schemaVersion to 2."));
        }
        if (descriptor.contract() != null && descriptor.contract() == Contract.VERSION) {
            return Optional.empty();
        }
        return Optional.of(new Violation(
                "contract-mismatch",
                "This plugin was built against contract %s; Rahdar is at contract %d."
                        .formatted(descriptor.contract(), Contract.VERSION),
                "Rebuild the plugin against the current rahdar API."));
    }

    private static Optional<Violation> secondSchema(PluginDescriptor descriptor) {
        if (descriptor.contract() != null) {
            return Optional.of(new Violation(
                    "contract-retired",
                    "plugin.json names a contract, which schemaVersion 2 replaces with api.",
                    "Remove contract and set api to %d.".formatted(Contract.API)));
        }
        Integer api = descriptor.api();
        if (api == null || api < 1) {
            return Optional.of(new Violation(
                    "api-version",
                    "plugin.json does not name the api it was built for.",
                    "Set api to %d.".formatted(Contract.API)));
        }
        if (api > Contract.API) {
            return Optional.of(new Violation(
                    "api-version",
                    "This plugin needs plugin API %d; this Rahdar has %d.".formatted(api, Contract.API),
                    "Upgrade Rahdar."));
        }
        if (api < Contract.OLDEST_API) {
            return Optional.of(new Violation(
                    "api-version",
                    "This plugin was built for plugin API %d; this Rahdar runs %d and later."
                            .formatted(api, Contract.OLDEST_API),
                    "Install a newer version of the plugin."));
        }
        return Optional.empty();
    }

    /** What the jar's classes need of Rahdar and this release does not have; empty when it fits. */
    public static List<Violation> linkProblems(Path jar) throws IOException {
        List<Violation> violations = new ArrayList<>();
        try (JarFile open = new JarFile(jar.toFile())) {
            link(open, open.stream().map(JarEntry::getName).toList(), violations);
        } catch (RuntimeException | StackOverflowError e) {
            throw new IOException("A class in the jar could not be read", e);
        }
        return violations.stream()
                .filter(v -> v.severity() == Violation.Severity.ERROR)
                .toList();
    }

    static void link(JarFile jar, List<String> entryNames, List<Violation> violations) throws IOException {
        new ApiLinkChecks(ApiCompatibility.class.getClassLoader()).check(jar, entryNames, violations);
    }
}
