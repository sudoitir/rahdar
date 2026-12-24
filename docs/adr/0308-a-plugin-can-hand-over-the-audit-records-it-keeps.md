# ADR-0308: A plugin can hand over the audit records it keeps

- Status: accepted. Builds on [ADR-0305](0305-legal-holds-are-part-of-the-audit-trail.md),
  [ADR-0306](0306-the-audit-trail-can-be-chained-so-that-nobody-changes-it-unseen.md) and
  [ADR-0307](0307-the-audit-chain-is-sent-to-security-tools.md).
- Date: 2026-12-24

## Context

Before Rahdar had legal holds, an audit chain and audit destinations, a plugin could offer them. Whoever leaves such a plugin
must not lose a hold for a moment, and what a receiver gets must go on: it uses the number of an entry as the id of a
document, so numbers may neither begin again nor be left out.

## Decision

A plugin that receives the trail may provide one `AuditKeeper`. **Rahdar asks and the plugin only answers.** So the order of the
steps, the checks and what is recorded are the same for every plugin, and a mistake in a plugin cannot leave it half done.

### Three steps

1. **Start,** by an administrator with `audit:chain`, `audit:forward` and `audit:hold`. The plugin's holds become legal holds at once,
   and are brought up to date every few seconds. The plugin goes on as before.
2. **Copy.** A job copies the chain into a table that nothing reads, in batches of 500, each with its place in one transaction. It
   checks every number and hash, and rests as long as it worked. It goes on where it was cut off, on any replica.
3. **Switch,** which is disabling or uninstalling the plugin. The plugin stops with its own locks in a transaction of its own, the
   last entries are copied, and in the transaction that disables the plugin the copied table and the chain's change names.

### What holds

- **Both change or neither does.** What Rahdar takes over commits with the plugin's new status.
- **The plugin cannot stand still for good.** Its transaction ends after 60 seconds by itself, and Rahdar commits nothing later
  than 40 seconds after it asked. The last part is at most 5,000 entries and 15 seconds.
- **No deadlock between the two connections:** Rahdar's transaction never touches the plugin's tables, and the plugin takes no lock
  of Rahdar's.
- **A batch that was on its way is not added.** The plugin asks `AuditHandOver.handedOver()` under the lock of its chain.
- **A chain of Rahdar's own is replaced** only by one that has all of its records. Its last number and hash are in the audit trail.
  With destinations of its own it is refused, because their places are numbers of the chain that goes.
- **Where the chain comes from is recorded** with the plugin, the first number, and the number and hash up to which it was copied.
- **What cannot be sent to from here arrives paused** and is named before. So does what was off.
- **Credentials are in memory only,** between the plugin's answer and Rahdar's own seal. They are in no record, log line or error.
- **Roles that could change the plugin's destinations or holds can change Rahdar's.** Only permissions that the plugin itself declares
  for the whole installation count, or a plugin could give rights away that nobody had.
- **A policy that names an operation of the plugin names Rahdar's too.** Otherwise the second person would be gone without a word.
  Policies that another plugin keeps cannot be changed; that is said.

### There is no way back

After the switch the chain goes on in Rahdar. The plugin would give out the same numbers a second time, so it cannot be started again
until its data is purged. Only a database backup from before leads back. This is in the preview, in the request that the
second person sees and in the guide, and needs `acceptAudit=true`. **A release before this one does not know the refusal:** after going back
to it, nobody may enable the plugin.

### Without a hand-over

- **Disabling is a pause:** nothing moves, and no audit record is deleted while the plugin cannot be asked.
- **Uninstalling keeps the holds.** They become legal holds; the chain and the destinations end.
- **A plugin that cannot be asked** may hold anything, so everything that was written until then is held by one legal hold. Somebody has to
  release it. An expired licence is no such case: it does not stop a plugin.
- **Giving up** deletes the copy. The holds stay until each is released.

### Older replicas

The start and the switch are refused while a replica of an older release runs. One that joins later does no harm: during the
copy it sees an unknown table that nothing refers to, and after the switch the chain is where it looks for it.

## Consequences

- During the copy the chain is in the database twice. The preview says how large it is, and refuses when a limit is set and
  would be nearly reached.
- What the plugin alerted on is not carried over. The audit delivery alert takes its place, and nobody hears it until there is a route.
- The last release of such a plugin must change nothing in its schema, so that the one before can be activated again until
  the switch.

## Alternatives considered

- **The plugin pushes what it has,** as with approval policies (ADR-0301). A chain of millions of entries needs a pace, a place to go on
  from and checks, and every plugin would have to write that.
- **Reading the plugin's tables directly.** Rahdar would have to know them, and the credentials are sealed with the plugin's key.
- **Copying into the chain itself.** An older replica and the verification would see half a chain, and one that is there already could
  not be replaced.
- **Beginning a new chain and leaving the old one behind.** Receivers would get number 1 again and overwrite what they have.
