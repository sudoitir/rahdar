# ADR-0314: A set of files declares what clusters have, and is compared first

- **Status**: accepted
- **Date**: 2026-12-25
- **Deciders**: Mahdi Amirabdollahi

## Context

Teams keep topics, quotas, access rules and alert rules in Git and review them there. To get them onto a cluster they script the API or
run a tool for each broker, and nothing says beforehand what a file would change. This record covers the whole of it; the
first part, `POST /sets/plan`, reads and compares, and changes nothing.

## Decision

1. **One format for every kind.** A set is YAML with `format: 1`, a name, its clusters under names of its own, and a list
   for each kind of entry. A second file says which registered cluster each name is and holds the values that differ between
   environments. A field that is left out is left alone; a written null takes an override away, and a blank is a mistake.
   Clusters are known by name and environment, never by id.
2. **One engine, and a kind is one class.** `SetKind` reads, checks and plans its own entries. A new kind, for any system,
   implements it and nothing else. Every change goes through the operations that exist, with their permissions, creation
   rules, approvals and audit.
3. **A missing entry deletes nothing by itself.** A set owns what it applied. What it owns and no longer declares is shown,
   and removed only when the caller asks for that.
4. **Drift is shown and never repaired** on its own. A person who changed a topic at night had a reason.
5. **Secrets are references.** A set names a secret and never holds one. A plan says only that a secret will be set, and
   shows the host of an address. The server reads no file and no environment variable for a set.
6. **The command line tool is part of the image that runs the server**, and calls the API with a token. There is no
   Terraform provider: it would keep a second state beside the one of the clusters.
7. **A partial failure is said plainly.** Brokers have no transaction over several changes. What was applied, what failed and
   what was not tried are listed, and nothing claims to roll back.

The file of clusters (ADR-0312) stays apart: it says what Rahdar connects to, belongs to whoever runs the server, and is
read without a request.

## How a plan stays honest

- An entry is one of create, change, unchanged, blocked or unknown. A cluster that does not answer, and a topic the account
  may not describe, are unknown and never create. More states will come, such as removal, and clients must accept them.
- Whether the caller may make the change is told beside the state, with the permission they lack. It hides neither the change
  nor what blocks it, so a read-only token in a pipeline sees the whole plan.
- There are two exceptions, where the answer itself would tell a reader what they may not see. The first is the address of a
  channel. Its host is looked up only for somebody who may change channels: whether a
  name resolves, and to an address inside, would tell a reader about the internal network. The entry then says that it was
  not checked, in words that are the same for every address, and its state can differ from what an approver sees.
- The second is a new topic. Kafka refuses a name that differs from an existing one only in dots and underscores, so its answer
  tells that a hidden topic exists. It is asked only for somebody who may create the topic. For others every new topic is a
  create that was not checked, with the same note, whatever Kafka would say.
- A plan is ready when no entry is blocked or unknown and every entry was checked. So it never claims more than was looked at.
- A cluster the caller may not see gets the words of one that does not exist, and an entry they may not read says nothing
  about whether it exists.
- Topics are asked for by name, in batches of 500, so the cost follows the set and not the cluster. Kafka itself checks the
  changes of topics and quotas, with the requests' validate-only option. It has none for access rules, so those are checked
  against the operations each type of resource has.
- What Kafka says against a change is passed on only where it is about the declared values. A topic whose name differs only in
  dots and underscores is named only to somebody who may read it, and the text of a policy, which the cluster's operators
  write and which can name anything, is shown only to somebody who may make the change.
- What Rahdar keeps, alert rules and channels, is planned first and apart. Each cluster has a time limit of its own, keeps what
  it answered before it hung, each batch of topics included, and one that got no turn says that it was not asked.
- Every mistake in the files is told at once, with its line, its entry and what to do. A message may repeat the name of a
  cluster, an entry or a field, and no other value; under a secret it repeats nothing.
- Anchors, aliases and tags are refused. That stops documents that grow when they are read, and a reviewer sees what is
  written.
- The etag covers both files, what was found and what would change, and not the caller's permissions: somebody who asks and
  somebody who approves get the same one when they may see the same. A channel that is blocked by its address,
  and a new topic that Kafka refuses, are the cases where they do not. Applying will plan again and compare the etag.

## Consequences

- Alert rules and channels are in the database, so they are planned also while their cluster does not answer.
- A plan cannot tell whether a stored secret is the one a reference names, and says so.
- What is in a plan can change before it is applied. Its etag then differs.
- A setting that equals the broker's default is not written to the topic. The plan says so.

## Open until sets are applied

- Who may use a set's name. Two teams that both write `set: orders` would share what it owns.
- A structured key for what a set owns. The name of an access rule is a sentence.
- `SetKind` returns text for people. Applying needs the change itself, so that it is not worked out twice.
- A new reference for a stored secret is not seen as a change.
- Taking a runbook address away: an update takes null as keep, so applying has to send empty text.

## Alternatives considered

- **Kubernetes resources and an operator.** They serve only Kubernetes, and would be a second engine.
- **One file for each kind.** An alert rule and the channel it notifies belong in one review.
- **Removing what is not declared.** A file moved to another folder would delete topics.
