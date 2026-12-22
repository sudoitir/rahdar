# ADR-0295: The approval gate may be decided by a provider of its own, after a plugin's

- Status: accepted. Amends [ADR-0179](0179-an-approval-gate-in-the-service-layer-asks-one-provider.md): the provider need
  not be a plugin. Amended by [ADR-0298](0298-approval-policies-are-part-of-the-product.md): the provider, what happens when
  an older replica joins, and which of its requests the sweep ends.
- Date: 2026-12-22

## Context

The gate asked one question in several places, "which provider plugin is meant to run?", and read `plugin_install` for
it. A provider that is part of the product has no install row. Giving it one would fake a plugin that cannot be disabled,
updated or purged.

## Decision

`ApprovalProviderRegistry.armed()` is the one answer to who decides, never cached:

1. An enabled provider plugin, also while it is down. The gate then fails closed; nothing stands in for it.
2. Otherwise the `BuiltInApprovalProvider`, while it says it enforces.
3. Otherwise nobody, and nothing is held.

- **The interface is in `kernel.gate`, the implementation in `kernel.approval`**, which cannot be switched off. Its id is
  `builtin`; a plugin id needs a hyphen, so no plugin can have it.
- **When the question fails, the gate fails closed** with `approval-unavailable`. The check that keeps
  two approvers asks too, and then refuses the access change. A sign-in that takes no role away asks nothing.
- **Break-glass works on that failure**, audited, because it is the way out of a broken provider. The gate status
  still answers, and a change that may weaken the gate counts as one that does, so it can be previewed.
- **Its requests are never swept as orphans.** While a plugin decides, or nobody can tell who does, they wait: they are
  not decided, and an approved one runs only if its provider decides again before its run window closes.
- **Asking for the same change again ends the old request** when it is allowed now, by whichever provider, or when another
  provider holds it now. An old approval cannot repeat a change that already ran. If the old request already runs, the
  new one is answered with it.
- **Replacing it carries `GATE_INTEGRITY`**: installing or enabling a provider plugin, as before, and now also rolling a
  plugin back to a version that was a provider.

## What a built-in provider must do

- **Switching it off cancels its open requests in the same transaction.** With nobody armed a change runs without being
  asked about, and an old request for it would repeat it once the provider is switched on again.
- **It enforces only once every live replica runs a release that has it.** An older replica does not gate for it, and
  its sweep cancels the requests.

## Consequences

Without such a provider nothing changes. The plugin API is the same, and so is its contract version.
