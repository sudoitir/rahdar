package io.github.sudoitir.rahdar.kernel.plugin.internal.validation;

import io.github.sudoitir.rahdar.kernel.core.NotFoundException;
import io.github.sudoitir.rahdar.kernel.core.ResourceForbiddenException;
import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.util.Set;

/** Which of Rahdar's types a plugin may use: the rule behind {@code docs/plugin-api.txt} (ADR-0315). */
public final class PluginApiTypes {

    /** What the API's own guards throw. {@code kernel.core} depends on no module, so it cannot carry the annotation. */
    private static final Set<Class<?>> CORE = Set.of(NotFoundException.class, ResourceForbiddenException.class);

    private PluginApiTypes() {}

    /** {@link PluginApi} on the type, or on a type it is nested in. */
    public static boolean isApi(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getEnclosingClass()) {
            if (c.isAnnotationPresent(PluginApi.class) || CORE.contains(c)) {
                return true;
            }
        }
        return false;
    }
}
