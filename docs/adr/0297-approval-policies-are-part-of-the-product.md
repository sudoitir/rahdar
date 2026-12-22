# ADR-0297: Approval policies are part of the product

- Status: accepted. Amends [ADR-0295](0295-the-gate-may-be-decided-by-a-provider-of-its-own.md): what happens when an older
  replica joins, and which permissions keep their holders.
- Date: 2026-12-22

## Context

The gate holds, shows, decides and runs a change that needs a second person, but nothing in the product said which
changes those are. Only a plugin could.

## Decision

`kernel.approval.policy` holds approval policies and is the `BuiltInApprovalProvider`. With no policy nothing is held.

- **A policy never changes, it gets a new version.** `approval_policy_version` only grows, and deleting adds a version too.
  A request names the versions that held it and keeps their rule, whatever the policy says later. The writer chooses id
  and number, so versions made elsewhere can be added as they are.
- **The strictest of the policies that cover a change holds it.** A change with `GATE_INTEGRITY` is held also when none
  covers it.
- **A change is covered by every place it acts on.** `GatedOperation.alsoActsOn` names those besides its scope, and copying
  messages names the target cluster. Only the built-in provider is told: `GateRequest` is a record of the plugin API.
  Who may approve still follows from the scope alone.
- **Changing a policy is `GATE_INTEGRITY`.** Whether a policy is the first or the last is part of the request, so nobody
  approves turning approvals off without having read it.
- **Deleting the last policy cancels the open requests in the same transaction**, waiting for one that is being decided.
  One that was being stored at that moment can escape. Nobody can decide it then, and the next first policy cancels it.

### Nobody is locked out

- Creating or changing a policy needs two people who hold `approval:decide` for the whole installation, counted from the
  tables. The pool of the armed provider is empty until there is a policy.
- Policy changes and access changes take one lock. The check on an access change takes it before it asks whether anything is
  held; otherwise it could miss a first policy that is not committed yet.
- While a plugin decides in front of existing policies, both approver permissions keep their two holders, because the
  policies decide as soon as the plugin is disabled.

### Mixed releases

Each replica records what its release can do in `rahdar_replica.capabilities`. An older one records nothing. The first
policy is refused while such a replica is alive, draining ones included. Comparing version numbers would also refuse during
every later upgrade, and could not tell two nightly builds apart.

One that joins afterwards runs changes without approval and cancels open requests, and nothing here can stop it. It is
logged every 30 seconds, whoever manages policies gets a notice, and the gate's status counts it. The policies stay in force
on the other replicas: answering "nobody decides" would open the gate everywhere.

### Permissions

`approval:decide` can be granted for a cluster; `approval:manage` is global. No built-in role is given either. The
administrator's role holds everything, so it has both, and that changes nothing until somebody creates a policy.

### With a plugin

A policy cannot be created while a provider plugin is enabled, because it would hold nothing. Existing ones can still be
changed or deleted, and the plugin decides about that.

## Consequences

- Every gated change reads the policies: one more indexed read, with a timeout of two seconds.
- A gate that cannot read them fails closed, and break-glass is the way out.
- An operation that does not know how much it affects says 0, so a policy with a minimum count does not cover it.
- Going back to a release without this turns approvals off without asking anyone.

## Alternatives considered

- **An optional feature module.** Switching it off would open the gate silently.
- **A table of current policies beside the history.** Two places that must agree, to save one indexed lookup.
- **Adding the places to `GateRequest`.** It breaks every plugin that builds or takes apart that record.
