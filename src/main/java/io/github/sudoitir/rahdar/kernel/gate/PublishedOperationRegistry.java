package io.github.sudoitir.rahdar.kernel.gate;

import io.github.sudoitir.rahdar.kernel.plugin.PluginBridge;
import io.github.sudoitir.rahdar.kernel.plugin.PluginHandle;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

/**
 * Every {@link PublishedOperation}, by the type of the operation it runs: Rahdar's own, and those of the plugins
 * attached on this replica, which run inside their plugin. One that names no operation, or one its requester must
 * complete, fails the boot, or its plugin's activation.
 */
@Component
public class PublishedOperationRegistry implements PluginBridge, SmartInitializingSingleton {

    private record Attached(PluginHandle handle, Map<String, PublishedOperation<?, ?>> byType) {}

    private final ObjectProvider<PublishedOperation<?, ?>> rahdarBeans;
    private final GatedOperationRegistry operations;
    private final Map<String, Attached> attached = new ConcurrentHashMap<>();
    private Map<String, PublishedOperation<?, ?>> rahdar = Map.of();

    public PublishedOperationRegistry(
            ObjectProvider<PublishedOperation<?, ?>> rahdarBeans, GatedOperationRegistry operations) {
        this.rahdarBeans = rahdarBeans;
        this.operations = operations;
    }

    @Override
    public void afterSingletonsInstantiated() {
        rahdar = index(rahdarBeans.orderedStream().toList(), operations.all());
    }

    public Optional<PublishedOperation<?, ?>> forType(String type) {
        return Optional.ofNullable(all().get(type));
    }

    /** The one type whose input is {@code inputType}; an input that several types share names none of them. */
    public String typeOf(Class<?> inputType) {
        List<String> types = all().entrySet().stream()
                .filter(entry -> entry.getValue().inputType() == inputType)
                .map(Map.Entry::getKey)
                .toList();
        if (types.size() != 1) {
            throw new IllegalStateException(inputType.getName() + " is the input of " + types + ", not of one type");
        }
        return types.getFirst();
    }

    /** All of them, ordered by type. */
    public Map<String, PublishedOperation<?, ?>> all() {
        Map<String, PublishedOperation<?, ?>> all = new TreeMap<>(rahdar);
        attached.values().forEach(plugin -> all.putAll(plugin.byType()));
        return all;
    }

    @Override
    public void attach(PluginHandle handle) {
        Map<String, PublishedOperation<?, ?>> published = index(
                handle.beansOfType(PublishedOperation.class).values().stream()
                        .<PublishedOperation<?, ?>>map(bean -> bound(handle, bean))
                        .toList(),
                handle.beansOfType(GatedOperation.class).values().stream()
                        .<GatedOperation<?>>map(bean -> bean)
                        .toList());
        if (!published.isEmpty()) {
            attached.put(handle.id(), new Attached(handle, published));
        }
    }

    @Override
    public void detach(PluginHandle handle) {
        attached.computeIfPresent(handle.id(), (id, current) -> current.handle() == handle ? null : current);
    }

    private static Map<String, PublishedOperation<?, ?>> index(
            Collection<PublishedOperation<?, ?>> published, Collection<GatedOperation<?>> operations) {
        Map<String, PublishedOperation<?, ?>> byType = new TreeMap<>();
        for (PublishedOperation<?, ?> bean : published) {
            GatedOperation<?> operation = operationOf(bean, operations.stream());
            if (operation.mode() == ExecutionMode.BY_REQUESTER) {
                throw new IllegalStateException(
                        "Operation \"%s\" is completed by its requester, so it cannot be published"
                                .formatted(operation.type()));
            }
            if (byType.putIfAbsent(operation.type(), bean) != null) {
                throw new IllegalStateException("Operation \"%s\" is published twice".formatted(operation.type()));
            }
        }
        return byType;
    }

    private static GatedOperation<?> operationOf(PublishedOperation<?, ?> bean, Stream<GatedOperation<?>> operations) {
        return operations
                .filter(operation -> operation.paramsType() == bean.paramsType())
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No gated operation takes the parameters %s"
                        .formatted(bean.paramsType().getName())));
    }

    private static <I extends Record, P extends Record> PublishedOperation<I, P> bound(
            PluginHandle handle, PublishedOperation<?, ?> bean) {
        @SuppressWarnings("unchecked")
        PublishedOperation<I, P> typed = (PublishedOperation<I, P>) bean;
        return new PluginBound<>(handle, typed);
    }

    private record PluginBound<I extends Record, P extends Record>(PluginHandle handle, PublishedOperation<I, P> bean)
            implements PublishedOperation<I, P> {

        @Override
        public Class<P> paramsType() {
            return bean.paramsType();
        }

        @Override
        public Class<I> inputType() {
            return bean.inputType();
        }

        @Override
        public String description() {
            return bean.description();
        }

        @Override
        public boolean reversible() {
            return bean.reversible();
        }

        @Override
        public P resolve(I input) {
            return ApprovalProviderRegistry.inPlugin(handle, () -> bean.resolve(input));
        }
    }
}
