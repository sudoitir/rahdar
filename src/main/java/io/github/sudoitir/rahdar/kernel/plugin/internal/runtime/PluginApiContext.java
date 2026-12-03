package io.github.sudoitir.rahdar.kernel.plugin.internal.runtime;

import io.github.sudoitir.rahdar.kernel.plugin.PluginApi;
import java.time.Clock;
import java.util.Map;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one curated {@link GenericApplicationContext} every plugin's own context is parented on
 * (design.md, task 6.1). Built once, from every main-context bean whose concrete class carries
 * {@link PluginApi}, registered under its main-context bean name — {@code perm} stays {@code perm}
 * — plus {@link Clock} and {@link JsonMapper}, registered explicitly because neither is a Rahdar
 * class we can annotate. Nothing here imports a platform or feature type: it only ever asks the
 * main context for beans by annotation or by a JDK/library type, which is what keeps this class
 * inside {@code kernel.plugin}'s own module boundary (its {@code allowedDependencies} is
 * {@code kernel.core} alone) while still curating beans that live in platform and feature modules.
 */
@Component
public class PluginApiContext {

    private final GenericApplicationContext context;

    public PluginApiContext(ApplicationContext mainContext) {
        GenericApplicationContext ctx = new GenericApplicationContext(new UncachedByTypeBeanFactory());
        Map<String, Object> exported = mainContext.getBeansWithAnnotation(PluginApi.class);
        // Only a bean whose own class carries @PluginApi: the lookup above also matches an
        // annotation inherited from an interface, and a contract interface a plugin implements
        // (ScheduledJob, SettingsContribution, ...) is API without making every core bean that
        // implements it visible to plugins.
        exported.forEach((name, bean) -> {
            if (ClassUtils.getUserClass(AopUtils.getTargetClass(bean)).isAnnotationPresent(PluginApi.class)) {
                ctx.getBeanFactory().registerSingleton(name, bean);
            }
        });
        ctx.getBeanFactory().registerSingleton("clock", mainContext.getBean(Clock.class));
        ctx.getBeanFactory().registerSingleton("jsonMapper", mainContext.getBean(JsonMapper.class));
        ctx.refresh();
        this.context = ctx;
    }

    /**
     * A bean factory that never reads as frozen. A frozen {@link DefaultListableBeanFactory} caches every by-type
     * lookup it answers, in softly referenced maps keyed by the requested type, and a plugin's context asks its
     * parent for each type it autowires, so the plugin's own classes would end up keyed in a factory that lives as
     * long as Rahdar and keep the plugin's classloader reachable after an unload. This factory holds registered
     * singletons only, no bean definitions, so answering by type without a cache costs a scan of a few dozen names.
     */
    private static final class UncachedByTypeBeanFactory extends DefaultListableBeanFactory {

        @Override
        public boolean isConfigurationFrozen() {
            return false;
        }
    }

    /** The parent every plugin's own {@code GenericWebApplicationContext} is built with. */
    public GenericApplicationContext context() {
        return context;
    }
}
