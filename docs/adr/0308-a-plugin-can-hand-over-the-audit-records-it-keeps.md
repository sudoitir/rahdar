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
   checks each entry's number, link, hash, and that the body is what the entry is about, and rests as long as it worked. Then the
   verification of the chain itself reads the copy and compares it with the trail. Both go on where they were cut off, on any
   replica.
3. **Switch,** which is disabling or uninstalling the plugin. The plugin stops with its own locks in a transaction of its own, the
   last entries are copied, and in the transaction that disables the plugin the copied table and the chain's change names.

### What holds

- **Both change or neither does.** What Rahdar takes over commits with the plugin's new status. Right before that the plugin is
  asked for its chain once more: when its transaction has ended, another replica may go on with it, and nothing is committed. When
  the database does not say whether it committed, the record of the switch says so as well.
- **Only what was seen happens.** With the plugin stopped and access locked, what follows is worked out again and compared with what
  was confirmed: destinations with their settings, gains, losses, policies and alert channels. This is done once before anything is
  disabled as well, because plugins that need this one are disabled first. When the one that decides about approvals is among them,
  its policies come here on the way, and that change is not held against the switch.
- **A chain that does not match the trail is taken, and nobody does that unawares.** The same verification that checks the chain in
  use reads the copy; a second comparison would miss what the first one finds. It runs once over everything and then over what was
  added since, so that little is left at the switch, and the switch waits until it has reached the last entry. What it finds is
  shown with the count and the first entry, is part of what is confirmed, and is in the record of the switch. It is not refused,
  because it can be evidence of tampering. What was confirmed holds until the first finding is another one, one of
  another kind is found, or the count has reached the next power of two: a plugin that writes every entry differently adds one with
  each record, and could otherwise never be left. Only a wrong number, link, hash or subject stops the copy, because a verification
  says nothing about any entry after it.
- **Older records are compared once,** and not again at the switch. A run after the first one compares the records from the lowest id
  on that got an entry or a place in the trail since. An outcome that the plugin does not chain is found, whichever entry it
  belongs to. A record that somebody changes or deletes after it was compared may be found only by a verification after the switch.
- **A very old record that gets its outcome at the last moment** makes that run long. When it takes more than the 15 seconds that the
  plugin stands still for it, the switch is refused with "try again"; by then the copy job has caught up.
- **A chain that began later is not taken while it is young.** A verification accepts that older records have no entry only when the
  chain began at least seven days ago, or whoever deletes entries could say the same. Until then the start and the switch are refused, and the message says that uninstalling
  without a hand-over is the way out.
- **A verification that began on the chain that was replaced** ends as cancelled; it says nothing about the new one.
- **A hold without any limit** begins in 1970, because a legal hold has to name something and an end would leave out what is written
  later. One that ends before it begins covers nothing and is left out by name. Any other hold that cannot be stored stands in the way
  before the switch and never stops the copy.
- **A hold that covers other records by now** in the plugin gets a second legal hold. The first is never narrowed.
- **Whoever holds a lock that the switch needs,** such as a backup that reads the chain, makes it fail after 5 seconds. The message says
  what it waited for.
- **Nothing waits for a name server under a lock.** Whether an address may be sent to is looked up before the transaction.
- **The plugin cannot stand still for good.** Its transaction ends after 60 seconds by itself, and Rahdar commits nothing later
  than 40 seconds after it asked. The last part is at most 5,000 entries and 15 seconds.
- **No deadlock between the two connections:** Rahdar's transaction never touches the plugin's tables, and the plugin takes no lock
  of Rahdar's.
- **A batch that was on its way is not added.** The plugin asks `AuditHandOver.handedOver()` under the lock of its chain.
- **Elasticsearch can get the last batch twice.** The id of a document there is the number and the hash of its entry, and a plugin may
  have used the number alone. A batch that arrived without the plugin storing that is then sent again under another id. The preview says so.
- **A chain of Rahdar's own is replaced,** and no record loses its entry by that. At the switch, under the lock of the chain and
  with purges of the trail held off, each own entry has its record in the copy, or the record is in the trail behind the end of the
  copy and is chained next. Otherwise the switch is refused, also when the plugin's chain is empty. A record that got its
  outcome before the plugin read it stands at a later place there and counts. The last own number and hash are in the audit trail:
  in the record of the switch, which is written before it, and in `REPLACE_AUDIT_CHAIN` after it. An audit record is
  never in the transaction of what it is about (ADR-0078), so a crash right after the commit can leave the second one out. With destinations of its own it is refused, because their places are numbers of the chain that goes.
- **Where the chain comes from is recorded** with the plugin, the first number, and the number and hash up to which it was copied.
- **What cannot be sent to from here arrives paused** and is named before. So does what was off. A destination whose credentials the
  plugin does not give arrives paused too; only the plugin that stands still gives them, so it is named in the record of the switch.
- **Credentials are in memory only,** between the plugin's answer and Rahdar's own seal. They are in no record, log line or error.
- **Roles that could change the plugin's destinations or holds can change Rahdar's.** Only permissions that the plugin itself declares
  for the whole installation count, or a plugin could give rights away that nobody had.
- **A policy that names an operation of the plugin names Rahdar's too.** Otherwise the second person would be gone without a word.
  Policies that another plugin keeps cannot be changed; that is said. So is a policy that also asks for a trait, because the new
  operation can have another one.

### There is no way back

After the switch the chain goes on in Rahdar. The plugin would give out the same numbers a second time, so it cannot be started again
until its data is purged. Only a database backup from before leads back. This is in the preview, in the request that the
second person sees and in the guide, and needs `acceptAudit=true`. The database refuses the start as well (trigger
`tg_plugin_install_audit_handed_over`), because a release before this one does not know of the hand-over.

### Without a hand-over

- **Disabling is a pause:** nothing moves, and no audit record is deleted while the plugin cannot be asked.
- **Uninstalling keeps the holds.** They become legal holds; the chain and the destinations end.
- **This is part of the kernel,** so it also holds where the feature with the chain is switched off.
- **A plugin that cannot be asked,** because it does not run on this replica whatever its status says, may hold anything, so everything that was written until then is held by one legal hold. Somebody has to
  release it. An expired licence is no such case: it does not stop a plugin.
- **Giving up** deletes the copy. The holds stay until each is released.

### Older replicas

The start and the switch are refused while a replica of an older release runs. One that joins later:

- **During the copy** it runs the plugin as before and never touches the copy. If somebody disables the plugin there, nothing moves
  and the copy waits. If somebody uninstalls it there, the holds that were taken over stay.
- **If it purges the plugin during the copy,** what was copied has no owner any more, and the copy job deletes it.
- **After the switch** the chain is where it looks for it, and the database refuses to start the plugin. A purge there deletes the
  hand-over with the plugin's row, by the foreign key, so the plugin can be installed again.
- The first release with a chain does not know destinations, so its purge does not wait for one that is behind. Only entries past the
  retention of the chain are affected, and the destination is sent a GAP for them.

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
