package io.github.sudoitir.rahdar.kernel.gate;

/**
 * An approval provider that is part of the product instead of a plugin (ADR-0295). It decides only while no provider
 * plugin is enabled, and only while it {@link #enforcing() enforces}; {@link ApprovalProviderRegistry#armed()} holds
 * that order. There is at most one bean of this type, and its module must be one that cannot be switched off: without
 * the bean, what it held could no longer be decided.
 *
 * <p>Not part of the plugin API: a plugin implements {@link ApprovalProvider}. The implementing class must not carry
 * {@code @PluginApi}, which would put it among the beans of every plugin.
 */
public interface BuiltInApprovalProvider extends ApprovalProvider {

    /**
     * The provider id on what it holds and on audit rows. A plugin id has at least two segments joined by a hyphen, so
     * no plugin can be installed under it.
     */
    String ID = "builtin";

    /**
     * Whether it holds anything now, which is what arms it. Asked on every gated call, and inside the transaction of an
     * access change, so it must be quick; and it must answer from the current state, never from a cache that another
     * instance could have made stale. Unlike a plugin's, it throws when it cannot tell, and the gate then fails closed:
     * neither answer may be guessed.
     */
    @Override
    boolean enforcing();

    /** The permission its approvers must hold; never null, and known whether or not it enforces. */
    String approverPermission();
}
