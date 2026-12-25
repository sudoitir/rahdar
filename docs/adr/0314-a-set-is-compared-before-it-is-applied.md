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
   environments. A field that is left out is left alone; null takes an override away.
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

- An entry is one of create, change, unchanged, blocked, forbidden or unknown. A cluster that does not answer, and a topic
  the account may not describe, are unknown and never create.
- A cluster the caller may not see gets the words of one that does not exist, and an entry they may not read says nothing
  about whether it exists.
- Topics are asked for by name, in batches of 500, so the cost follows the set and not the cluster. The cluster itself
  checks the changes, with the requests' validate-only option.
- Every mistake in the files is told at once, with its line, its entry and what to do. No message repeats a value.
- Anchors, aliases and tags are refused. That stops documents that grow when they are read, and a reviewer sees what is
  written.

## Consequences

- Alert rules and channels are in the database, so they are planned also while their cluster does not answer.
- A plan cannot tell whether a stored secret is the one a reference names, and says so.
- What is in a plan can change before it is applied. Its etag names exactly what was seen.

## Alternatives considered

- **Kubernetes resources and an operator.** They serve only Kubernetes, and would be a second engine.
- **One file for each kind.** An alert rule and the channel it notifies belong in one review.
- **Removing what is not declared.** A file moved to another folder would delete topics.
