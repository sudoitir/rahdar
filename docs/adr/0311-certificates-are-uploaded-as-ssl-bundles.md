# ADR-0311: Certificates are uploaded as SSL bundles

- **Status**: accepted
- **Date**: 2026-12-24
- **Deciders**: Mahdi Amirabdollahi

## Context

A broker with a private authority, or one that asks for a client certificate, needed a Spring SSL bundle in Rahdar's own
configuration: files on every replica, a restart, and a name typed by hand into the connection. The person who connects
clusters often cannot change the server, and a renewal needed both of them.

## Decision

1. **An uploaded certificate is an SSL bundle.** It is registered in Spring's bundle registry under its name, so
   connections keep naming a bundle as they always have, and configured and uploaded ones work side by side. A name from
   the configuration cannot be taken, and keeps its meaning if it appears later.
2. **It holds PEM**: the authorities to trust, a client certificate with its private key, or both. The key must be the
   certificate's. An encrypted key is opened before anything is stored or held for approval, so
   its password is never kept.
3. **The private key is sealed** like every other secret (ADR-0132), rotated with them, never returned, and redacted from
   a request that waits for approval. The certificates themselves are public and are shown.
4. **Replacing one is the renewal.** Every replica reads it again over the bus (ADR-0152), and once in 30 seconds in case
   it missed the signal. It then connects the clusters that use it again, as after an edit of their account. Receivers that
   are open, of a capture or a transfer, are left alone: cutting them would stop work in progress, and they take the new
   certificate when their link drops. To shut out a stolen key at once, revoke it at the broker. A certificate in use cannot
   be deleted.
5. **It takes the right to manage clusters everywhere**, because one certificate decides whom many clusters trust.
   Someone who manages one cluster can still name one. Each change is audited and can be held for approval.

## Consequences

- During a rolling upgrade the previous release cannot use an uploaded certificate, and a key rotation it runs skips
  their keys. Upload and rotate once every replica is upgraded.
- A rollback to an earlier release leaves the table alone, and connections that name an uploaded certificate cannot be
  made until Rahdar is upgraded again.
- Spring's registry has no removal: a deleted name stays registered until the restart, as a bundle that trusts nobody.
- A cluster's connection saved at the very moment its certificate is deleted can end up naming a deleted one. It says so
  when it connects, and choosing another one mends it.
- Expiry is shown in Administration; it raises no alert yet.

## Alternatives considered

- **Certificates inside each connection.** A renewal would touch every cluster, and each connection form would grow.
- **PKCS#12 and JKS uploads.** They need a password for everything and hide what they hold. `openssl pkcs12` turns the
  first into PEM, and `keytool -importkeystore` the second into the first.
