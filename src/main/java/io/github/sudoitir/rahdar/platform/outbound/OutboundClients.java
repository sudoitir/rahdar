package io.github.sudoitir.rahdar.platform.outbound;

import io.github.sudoitir.rahdar.kernel.plugin.PluginBridge;
import io.github.sudoitir.rahdar.kernel.plugin.PluginHandle;
import io.github.sudoitir.rahdar.kernel.plugin.PluginScopedBeans;
import io.github.sudoitir.rahdar.platform.broker.EndpointPolicy;
import io.github.sudoitir.rahdar.platform.broker.EndpointRefusedException;
import io.github.sudoitir.rahdar.platform.outbound.OutboundException.Reason;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.net.ssl.SSLContext;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Makes the clients, and gives each plugin a {@link PluginOutbound} whose clients are closed when it is turned off. */
@Component
@RequiredArgsConstructor
public class OutboundClients implements PluginScopedBeans, PluginBridge {

    static final String BEAN_NAME = "pluginOutbound";

    /** Enough for one that fetches and one that replaces it. */
    private static final int TOKEN_CONNECTIONS = 2;

    private final EndpointPolicy policy;
    private final SslBundles bundles;
    private final ObjectMapper mapper;
    private final Clock clock;

    /** A client the caller closes. */
    public OutboundHttp http(HttpSpec spec) {
        BundledClient http = new BundledClient(policy, "baseUrl", bundles, spec.certificate(), spec.concurrency());
        if (spec.auth() instanceof OutboundAuth.ClientCredentials account) {
            BundledClient tokenHttp =
                    new BundledClient(policy, "tokenUrl", bundles, account.certificate(), TOKEN_CONNECTIONS);
            return new ServiceClient(
                    spec, http, new ClientCredentialsTokens(account, tokenHttp, mapper, clock), tokenHttp);
        }
        return new ServiceClient(spec, http, null, null);
    }

    /** Another object after the certificate was replaced, and null when there is none so named. */
    public Object certificateState(String certificate) {
        return certificate != null && bundles.getBundleNames().contains(certificate)
                ? bundles.getBundle(certificate)
                : null;
    }

    public void requireAllowed(String field, String endpoint) {
        try {
            policy.requireAtConnect(field, endpoint);
        } catch (EndpointRefusedException e) {
            throw new OutboundException(Reason.REFUSED_ADDRESS, e.getMessage(), e);
        }
    }

    public Optional<SSLContext> tls(String certificate) {
        return bundles.getBundleNames().contains(certificate)
                ? Optional.of(bundles.getBundle(certificate).createSslContext())
                : Optional.empty();
    }

    public boolean hasCertificate(String name) {
        return bundles.getBundleNames().contains(name);
    }

    List<String> certificates() {
        return bundles.getBundleNames().stream().sorted().toList();
    }

    @Override
    public Map<String, Object> beansFor(String pluginId) {
        return Map.of(BEAN_NAME, new PluginOutbound(this));
    }

    @Override
    public void attach(PluginHandle handle) {
        // Its clients are made as it asks for them.
    }

    /** A call that waits for a server would keep the plugin from being unloaded. */
    @Override
    public void letGo(PluginHandle handle) {
        handle.applicationContext().getBean(BEAN_NAME, PluginOutbound.class).destroy();
    }

    @Override
    public void detach(PluginHandle handle) {
        // They end with its context.
    }
}
