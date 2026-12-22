# ADR-0298: Approval policies are part of the product

- Status: accepted. Amends [ADR-0295](0295-the-gate-may-be-decided-by-a-provider-of-its-own.md): what happens when an older
  replica joins, and which permissions keep their holders. Amended by
  [ADR-0301](0301-a-plugins-approval-policies-wait-and-take-over-when-it-is-disabled.md): policies can come from a plugin or a
  file while a plugin decides.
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
- **A minimum counts messages or records, and only a known number of them.** An effect says 0 when it does not know, so 0
  meets every minimum. A bulk run counts queues and an address deletion counts itself, so a minimum never lets those by.
- **A change is covered by every place it acts on**, and approving it needs `approval:decide` on each.
  `GatedOperation.alsoActsOn` names those besides its scope, and a transfer names the target cluster. At the vote they are
  worked out again from the sealed parameters. When nobody may approve on all of them the change is refused at once, and
  whoever asked is told when that becomes so later. A provider plugin sees one scope as before: `GateRequest` is a record
  of the plugin API.
- **What can take brokers out of a policy's reach is `GATE_INTEGRITY`.** A policy names clusters and environments by id, so
  that is moving a cluster to another environment, deleting an environment or a cluster, and changing an address of a
  cluster or a node. Registering is not: brokers that a cluster has already are refused. Renaming changes no id. Policies
  name no team, role or person; who may approve is guarded separately. A provider plugin sees the trait too.
- **Changing a policy is `GATE_INTEGRITY`.** Whether a policy is the first or the last is part of the request, so nobody
  approves turning approvals off without having read it.
- **Deleting the last policy cancels the open requests in the same transaction**, waiting for one that is being decided.
  One that was being stored at that moment can escape. The sweep cancels it a minute later, if no plugin is enabled and
  there is no policy, asked under the lock. A failed read never counts as no policy. The next first policy cancels it too.

### Nobody is locked out

- Creating or changing a policy needs two people who hold `approval:decide` for the whole installation, counted from the
  tables. The pool of the armed provider is empty until there is a policy.
- Policy changes and access changes take one lock. The check on an access change takes it before it asks whether anything is
  held; otherwise it could miss a first policy that is not committed yet.
- A policy that covers changes of policies, or `GATE_INTEGRITY`, may ask for a second factor only while two approvers can
  prove one here. An account of a directory that signs in with its password can. One that uses single sign-on cannot: the
  session does not say what its provider asked for. Taking the factor away afterwards is not prevented; break-glass helps.
- While a plugin decides in front of existing policies, both approver permissions keep their two holders, because the
  policies decide as soon as the plugin is disabled.

### Mixed releases

Each replica records what its release can do in `rahdar_replica.capabilities`. An older one records nothing. The first
policy is refused while such a replica is alive, draining ones included. Comparing version numbers would also refuse during
every later upgrade, and could not tell two nightly builds apart.

One that joins afterwards runs changes without approval and cancels open requests, and nothing here can stop it. It is
logged every 30 seconds, whoever manages policies gets a notice, and the gate's status counts it. The policies stay in force
on the other replicas: answering "nobody decides" would open the gate everywhere.

A later step hands an installation over from a plugin to these policies. It must refuse the switch while a live replica
cannot gate, for the same reason as the first policy.

### Permissions

`approval:decide` can be granted for a cluster; `approval:manage` is global. No built-in role is given either. The
administrator's role holds everything, so it has both, and that changes nothing until somebody creates a policy.

### With a plugin

A policy cannot be created while a provider plugin is enabled, because it would hold nothing. Existing ones can still be
changed or deleted, and the plugin decides about that.

## Consequences

- Every gated change reads the policies: one more indexed read, with a timeout of two seconds.
- A gate that cannot read them fails closed, and break-glass is the way out.
- A small change of unknown size is held although a minimum was set. When its size is known by the time it runs, it grew
  past what was approved and has to be asked for again. The other way round is not noticed: a size that is no longer known
  passes the tolerance.
- A policy for a cluster or an environment does not cover access grants, which belong to the whole installation.
- Going back to a release without this turns approvals off without asking anyone.

## Alternatives considered

- **An optional feature module.** Switching it off would open the gate silently.
- **A table of current policies beside the history.** Two places that must agree, to save one indexed lookup.
- **Adding the places to `GateRequest`.** It breaks every plugin that builds or takes apart that record.
