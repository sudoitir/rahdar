package io.github.sudoitir.rahdar.kernel.approval.policy;

import io.github.sudoitir.rahdar.kernel.gate.ApprovalHandOver;
import io.github.sudoitir.rahdar.kernel.plugin.PluginScopedBeans;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * Gives each plugin its {@link ApprovalHandOver} (ADR-0111). Every plugin gets one, because which of them is the provider
 * is known only once it is enabled; for any other one each call is refused.
 */
@Component
@RequiredArgsConstructor
class HandOverBeans implements PluginScopedBeans {

    static final String BEAN_NAME = "approvalHandOver";

    /** Asked for when needed: the plugin runtime collects the beans of this type while it is being built. */
    private final ObjectProvider<PolicyHandOver> handOver;

    @Override
    public Map<String, Object> beansFor(String pluginId) {
        return Map.of(BEAN_NAME, new Scoped(handOver, pluginId));
    }

    private record Scoped(ObjectProvider<PolicyHandOver> handOver, String pluginId) implements ApprovalHandOver {

        @Override
        public Result preview(Policies policies) {
            return handOver.getObject().preview(pluginId, policies);
        }

        @Override
        public Result stage(Policies policies) {
            return handOver.getObject().stage(pluginId, policies, PolicyHandOver.Source.PLUGIN);
        }

        @Override
        public void withdraw() {
            handOver.getObject().withdraw(pluginId);
        }
    }
}
