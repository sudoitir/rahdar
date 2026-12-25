# ADR-0312: Clusters can be declared in a file

- **Status**: accepted
- **Date**: 2026-12-24
- **Deciders**: Mahdi Amirabdollahi

## Context

A platform team that installs Rahdar with Helm still had to register every cluster by hand or script the API with a token,
and do it again after a rebuild. What was registered lived only in the database, so it could not be reviewed.

## Decision

1. **One YAML file**, named by `RAHDAR_CLUSTERS_FILE`. An entry is the body of `POST /clusters`, checked by the same rules,
   with the environment by name. There is no second vocabulary to keep in step.
2. **Secrets are references**, to a file or an environment variable. No message repeats a value.
3. **The file wins.** One replica reads it every minute. What was applied is remembered as a sealed digest that covers the
   secrets, so an unchanged file asks nothing of a broker, a rotated secret is applied, and the digest cannot be used to
   guess a password. An entry replaces the whole connection once a broker answers it, and the console refuses to change or
   remove the cluster, or to move it out of an environment the entry gives.
4. **Removing an entry never removes a cluster.** History, grants and alert rules would go with it, and a file mounted
   wrongly must not cost them. The cluster goes back to the console.
5. **No approval is asked.** Whoever writes the file already decides how the server runs. Every change is audited as the
   system's.
6. **A failure waits longer each time**, up to 30 minutes: a wrong password that is tried every minute locks an account.
   Each replica counts for itself, so with several of them the first tries are closer together.
7. **The address of one Artemis node stays with the console.** The file cannot express it, and a cluster whose brokers
   advertise addresses Rahdar cannot reach needs it. It asks for the right to change the cluster and passes the approval
   gate, as on any cluster; whoever sets it decides where the declared account is sent.

## Consequences

- Replicas with different files take turns applying them. They must mount the same one.
- With the setting removed, declared clusters are edited in the console again. When it returns, every entry is applied afresh.
- A replica of the previous release still edits a declared cluster during a rolling upgrade. The file does not undo that
  edit until its entry changes.

## Alternatives considered

- **A Kubernetes operator with a resource for each cluster.** It serves only Kubernetes, and needs rights in the cluster.
- **A Terraform provider.** It can be built on the API and service accounts, and does not help a fresh install start complete.
