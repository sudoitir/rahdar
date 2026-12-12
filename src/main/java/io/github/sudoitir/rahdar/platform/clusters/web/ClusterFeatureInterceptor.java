package io.github.sudoitir.rahdar.platform.clusters.web;

import io.github.sudoitir.rahdar.platform.clusters.ClusterFeatureService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * Makes the API agree with the screen (ADR-0258): a request that acts through a feature the cluster cannot do gets the
 * reason the screen shows (409 {@code feature-unavailable}, or 404 when the system has no such feature), so an API
 * client or an agent never meets a different truth. What the cluster has not established passes.
 */
@Component
class ClusterFeatureInterceptor implements HandlerInterceptor {

    private static final PathPattern CLUSTER =
            PathPatternParser.defaultInstance.parse(ClusterFeatureRoutes.PREFIX + "/**");

    private final ClusterFeatureService features;

    ClusterFeatureInterceptor(ClusterFeatureService features) {
        this.features = features;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        ClusterFeatureRoutes.featureOf(request.getMethod(), path).ifPresent(feature -> {
            PathPattern.PathMatchInfo match = CLUSTER.matchAndExtract(PathContainer.parsePath(path));
            UUID clusterId = clusterId(match == null ? null : match.getUriVariables());
            if (clusterId != null) {
                features.require(clusterId, feature);
            }
        });
        return true;
    }

    private static UUID clusterId(Map<String, String> variables) {
        try {
            return variables == null ? null : UUID.fromString(variables.get("clusterId"));
        } catch (IllegalArgumentException _) {
            return null;
        }
    }
}
