# ADR-0316: A plugin names an API, and its code is checked

- **Status**: accepted
- **Date**: 2026-12-25
- **Deciders**: Mahdi Amirabdollahi
- **Amends**: [ADR-0099](0099-runtime-plugins-are-child-contexts-installed-from-the-ui.md), [ADR-0102](0102-the-plugin-api-is-published-to-central-and-npm.md) and [ADR-0315](0315-a-plugin-can-add-a-kind-of-cluster.md)

## Context

One contract number, compared for equality, refused every plugin at each of its 21 raises, although most plugins used
nothing that had changed. The number also promised more than it knew: a plugin with the right one could still name a
method that was gone, and failed only when an operator reached it.

## Decision

1. **The code answers whether a plugin fits.** Every Rahdar type and member that its classes name has to exist, and every
   method Rahdar calls on them has to be implemented. This runs in the author's build, at upload, and on each replica
   before a stored plugin starts. Class files are read, never loaded.
2. **A number is left for meaning.** `plugin.json` with `schemaVersion: 2` names an `api`. It is raised only when
   something keeps its shape and means something else, or on a deliberate break. Rahdar runs a range of them.
3. **`schemaVersion: 1` stays readable**, with the contract 21 it names, so a plugin of the release before runs on.
   `clusterKinds` and a metric's `of` need the second.
4. **A second manifest waits for every replica.** An older release cannot read it and would mark the plugin failed for all, so
   uploading and activating one is refused while such a replica runs.
5. **A type outside the plugin API is a warning.** A plugin is trusted code: this check is about compatibility, not safety.
6. japicmp is gone. The committed `docs/plugin-api.txt` does its work on every pull request.

## Consequences

- An upgrade that takes a member away stops only the plugins that use it, and says which member.
- A changed behaviour behind the same signature is not found by the check. That is what raising `api` is for.
- Reading a plugin's classes at start costs a moment for each stored jar, once per process.
- A plugin that asks at run time whether a newer Rahdar type is there still names it, and is refused by a release without it.
- A library of Rahdar's that a plugin uses directly (Spring, Jackson) is not checked.
