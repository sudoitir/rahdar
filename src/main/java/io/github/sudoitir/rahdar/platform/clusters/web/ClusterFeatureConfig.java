package io.github.sudoitir.rahdar.platform.clusters.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Registers {@link ClusterFeatureInterceptor} for every cluster-scoped request. */
@Configuration
class ClusterFeatureConfig implements WebMvcConfigurer {

    private final ClusterFeatureInterceptor interceptor;

    ClusterFeatureConfig(ClusterFeatureInterceptor interceptor) {
        this.interceptor = interceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(interceptor).addPathPatterns(ClusterFeatureRoutes.PREFIX + "/**");
    }
}
