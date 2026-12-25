package io.github.sudoitir.rahdar.platform.pluginclusters.web;

import io.github.sudoitir.rahdar.platform.pluginclusters.PluginClusterService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Answers a request that is for a broker and names a plugin's cluster, before anything looks for a broker behind it. One who
 * may not see the cluster gets the not found of the route itself.
 */
@Configuration
@RequiredArgsConstructor
class BrokerRoutesConfig implements WebMvcConfigurer {

    private static final String CLUSTER = "/api/{version}/clusters/{clusterId}";

    private final PluginClusterService service;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new BrokersOnly())
                .addPathPatterns(CLUSTER, CLUSTER + "/**")
                .excludePathPatterns(
                        CLUSTER + "/p/**", CLUSTER + "/metrics/**", CLUSTER + "/alerts/**", CLUSTER + "/audit/**");
    }

    private final class BrokersOnly implements HandlerInterceptor {
        @Override
        public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
            if (request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE) instanceof Map<?, ?> variables
                    && variables.get("clusterId") instanceof String id) {
                service.requireBroker(id);
            }
            return true;
        }
    }
}
