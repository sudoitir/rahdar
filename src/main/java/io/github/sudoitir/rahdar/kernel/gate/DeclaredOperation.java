package io.github.sudoitir.rahdar.kernel.gate;

import java.util.Set;

/** What most of Rahdar's own gated operations share: one version, fixed traits, run again by Rahdar once approved. */
public abstract class DeclaredOperation<P extends Record> implements GatedOperation<P> {

    private final String type;
    private final Class<P> paramsType;
    private final Set<Trait> traits;

    protected DeclaredOperation(String type, Class<P> paramsType, Set<Trait> traits) {
        this.type = type;
        this.paramsType = paramsType;
        this.traits = traits;
    }

    @Override
    public String type() {
        return type;
    }

    @Override
    public int version() {
        return 1;
    }

    @Override
    public Class<P> paramsType() {
        return paramsType;
    }

    @Override
    public Set<Trait> traits(P params) {
        return traits;
    }

    @Override
    public ExecutionMode mode() {
        return ExecutionMode.ON_APPROVAL;
    }

    @Override
    public Set<String> redactedPaths() {
        return Set.of();
    }
}
