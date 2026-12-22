# ADR-0299: A plugin's approval policies wait, and take over when it is disabled

- Status: accepted. Amends [ADR-0295](0295-the-gate-may-be-decided-by-a-provider-of-its-own.md): the enabled provider
  cannot stop being one by an update. Amends [ADR-0298](0298-approval-policies-are-part-of-the-product.md): policies can come
  from elsewhere while a plugin decides.
- Date: 2026-12-22

## Context

Installations that use an approval plugin have policies, their history and approvers in it. Moving to the built-in
policies by hand means a time in which nothing is held, or in which nobody may approve.

## Decision

**Policies are stored first and decide later.** The plugin hands them over while it still decides. Disabling or
uninstalling it is the switch.

### What waits is kept apart

`approval_policy_staged` has the shape of `approval_policy_version`. In the transaction that disables the plugin its rows
move there. Storing them in the policy table at once would have been simpler, but that table only grows: a hand-over that
is given up would leave deletions with version numbers the plugin uses next.

**There is no moment without a provider.** One commit changes both. `armed()` asks for the plugin first and for the policies
in a later statement, so whoever sees the plugin gone sees what it left. The host now marks the plugin as disabled before
it stops it. It was the other way round, and a refusal in that transaction would have left a stopped plugin that
still decides, which refuses every change.

### Handing over

- **A version is known by policy id and number.** The same again changes nothing. A version that is here with other content
  is refused and never overwritten. Its author and time come from where it was made, and are shown as such.
- **Only the version that would decide meets every rule of a policy.** Earlier ones may name types that are gone.
- **One that cannot be taken holds back all,** unless the caller leaves it out. What was left out is remembered, shown, and
  makes the switch ask for a confirmation.
- **It is audited and not gated.** It changes nothing that is held, and a provider that denies everything would deny it. So
  somebody could hand over weak policies. The request to disable the plugin therefore shows what each policy says and
  who handed it over, a second person approves it, and it has to be asked for again when the policies change meanwhile.
- **`ApprovalHandOver`** is the way in for a plugin, bound to its id and refused unless it is the enabled provider. The
  contract version stays: nothing a plugin has changes.
- **A file does the same** for a plugin that cannot be updated ([format](../approval-policies-file.md)). With no plugin it is a
  gated change, `approval-policy.import`, that has to meet what a first policy does.

### Who may approve

Roles that hold the plugin's approver permission get `approval:decide`, and those with the one it names for managing get
`approval:manage`. A role is granted at a scope, so nobody gets more, or elsewhere. The managing permission has to be
the plugin's own and of global scope; otherwise a plugin or a file could make managers of anybody. A file that changes
roles needs `user:admin` too. API tokens get nothing: their permissions were chosen one by one.

- **At the hand-over and again at the switch.** Whoever got the plugin's permission in between gets the built-in one, and
  who lost it loses it.
- **Giving up takes them back.** Until the switch they mean nothing, but left behind they would come alive with a later one,
  for people who may have lost the right in the plugin long ago. What each role got is recorded for that. A role that had the
  permission before is never touched.

### The switch

It is refused while an instance runs a release without policies, while fewer than two people could approve, and while a
policy that waits cannot take effect. Break-glass passes these by. When nothing takes over although the plugin holds
something, or a policy was left out, it needs `acceptUnheld=true`, also under break-glass. All of it is checked before the
request is held and again in the transaction, under the lock that access changes and policy changes take.

- **A type of a stopped plugin is no obstacle.** It was known when it was handed over, and nothing of that type can run.
- **Open requests of the plugin are cancelled** and their requesters told, as before. The request to disable lists them.
- **An update or rollback of the enabled provider to a version that is not one is refused.** It would be a switch that
  nobody was told about. Disable it first.
- **An older instance that disables the plugin knows none of this.** The policies take over within half a minute, by a job.

### Going back

Enabling the plugin makes it decide again. The built-in policies stay and wait behind it, and both kinds of approvers keep
their two holders (ADR-0298). Nothing flows from here to the plugin: it decides by what it had.

At the next hand-over each policy is compared again:

| Changed since | What happens |
| --- | --- |
| Only in the plugin | Its new versions are added and decide |
| Only here | The version here decides, reported as `NEWER_HERE` |
| In both | Refused. Change the policy here to what it should say and leave the plugin's out |
| Deleted here, in force in the plugin | Refused, so that it does not vanish unnoticed |

## Consequences

- A policy of a plugin that counted queues or an unknown size against its minimum now covers those changes whatever the
  minimum (ADR-0298). More is held after the switch, not less.
- A policy that names an emergency brake, or asks for a second factor that the approvers cannot prove here, has to be
  changed before the switch.
- A plugin that edits policies after handing over has to hand over again; what it did not hand over is not taken.
- An import that a second person approves has to fit in what a request may hold, 64 KiB. A long history goes in parts,
  the newest versions first.
- Which channels are told about requests is not handed over yet. The file has a place for it.

## Alternatives considered

- **Reading the plugin's tables.** It ties the product to the schema of a plugin it does not control.
- **Carrying open requests over.** It changes the most critical code for requests that live 30 days at most.
- **Giving the permissions only at the switch.** Nobody could see before it who would be able to approve.
