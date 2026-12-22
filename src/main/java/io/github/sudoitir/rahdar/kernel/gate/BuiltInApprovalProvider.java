package io.github.sudoitir.rahdar.kernel.gate;

import java.util.Collection;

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
     * Whether it holds anything now, which is what arms it.
     *
     * <ul>
     *   <li>It is asked on every gated call, and inside the transaction of an access change, and nothing bounds the
     *       call: it must be quick, and a query it makes needs a short timeout of its own.
     *   <li>It answers from the current state, never from a cache that another instance could have made stale.
     *   <li>It must not call {@link ApproverPool#size()}, which asks which provider is armed and so calls this again.
     *   <li>It must not start while a live replica runs a release that does not have it. An older replica neither
     *       holds anything for it nor keeps what it held: its sweep cancels requests of a provider it does not know. One
     *       that joins later does not change the answer, which would open the gate on every other replica too.
     *   <li>Unlike a plugin's, it throws when it cannot tell, and the gate then fails closed: neither answer may be
     *       guessed.
     * </ul>
     */
    @Override
    boolean enforcing();

    /**
     * {@link #decide(GateRequest)}, told of everywhere the change acts.
     *
     * @param places the scope of the request first, then those the operation names besides it ({@link
     *     GatedOperation#alsoActsOn})
     */
    default GateDecision decide(GateRequest request, Collection<OperationScope> places) {
        return decide(request);
    }

    /** The permission its approvers must hold; never null, and known whether or not it enforces. */
    String approverPermission();
}
