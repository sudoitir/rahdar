package io.github.sudoitir.rahdar.kernel.auditfeed;

import io.github.sudoitir.rahdar.kernel.audit.AuditHandOver;
import io.github.sudoitir.rahdar.kernel.auditfeed.AuditHandOvers.HandOver;
import io.github.sudoitir.rahdar.kernel.plugin.PluginScopedBeans;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Gives each plugin its {@link AuditHandOver} (ADR-0111). */
@Component
@RequiredArgsConstructor
class AuditHandOverBeans implements PluginScopedBeans {

    private final AuditHandOvers handOvers;

    @Override
    public Map<String, Object> beansFor(String pluginId) {
        return Map.of("auditHandOver", new Scoped(handOvers, pluginId));
    }

    private record Scoped(AuditHandOvers handOvers, String pluginId) implements AuditHandOver {

        @Override
        public boolean handedOver() {
            return handOvers.find(pluginId).filter(HandOver::done).isPresent();
        }
    }
}
