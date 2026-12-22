# ADR-0295: The approval gate may be decided by a provider of its own, after a plugin's

- Status: accepted. Amends [ADR-0179](0179-an-approval-gate-in-the-service-layer-asks-one-provider.md): the provider need
  not be a plugin.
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
- **When the question fails, the gate fails closed** with `approval-unavailable`. An approved request that has not started
  stays approved and is tried again.
- **Two things do not stop on that failure.** Break-glass bypasses, audited, because it is the way out of a broken
  provider. The check that keeps two approvers assumes the built-in provider enforces, so it still refuses a change that
  takes approvers away and lets every other access change and sign-in through.
- **Its requests are never swept as orphans.** While a plugin decides they wait, and cannot be decided or run. Asking for
  the same thing again cancels the old request and asks the provider that decides now.
- **Replacing it carries `GATE_INTEGRITY`**: installing or enabling a provider plugin, as before, and now also rolling a
  plugin back to a version that was a provider.

## Consequences

Without such a provider nothing changes. The plugin API is the same, and so is its contract version.
