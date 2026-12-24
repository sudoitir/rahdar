# ADR-0307: The audit chain is sent to security tools

- Status: accepted. Builds on [ADR-0306](0306-the-audit-trail-can-be-chained-so-that-nobody-changes-it-unseen.md) and
  [ADR-0190](0190-audit-records-reach-plugins-in-commit-order-and-retention-waits-for-them.md).
- Date: 2026-12-23

## Context

An installation has to be able to send its audit records to the tools its security team watches. A copy that stands somewhere
else is also what the chain needs to be proof against whoever administers the database.

## Decision

The feature `auditexport` sends the entries of the chain to **audit destinations**: syslog over TLS, a webhook, Splunk's HTTP
Event Collector and Elasticsearch.

### What is sent

- **Entries of the chain, not records of the trail.** Every message has the entry's number, its hash and the one before, so a
  receiver can drop duplicates and see that nothing is missing. Receivers parse these messages, so the formats do not change;
  tests hold them to files that were written from their description.
- **The names in the formats are neutral and fixed:** the syslog app name and the Splunk source `rahdar`, the message ids and kinds
  `EVENT`, `GAP` and `ANCHOR`, and the webhook headers `X-Audit-Signature` and `X-Audit-Delivery`. The Splunk source type is a
  setting, `rahdar:audit` for a new destination. It is stored with each one and stays when a change leaves it out, because
  searches name it.
- **Elasticsearch needs a mapping for `body.params` and `body.outcomeDetail`,** because each action has parameters of its own. Left
  to itself, it takes the type of a field from the first record and refuses a later one with another type, and any with more than
  1,000 fields in all, and then the destination stands still. An index template that is there before the first record prevents that:
  `flattened` with `ignore_above` for the parameters, which can still be searched, and an object with `enabled: false` for the
  outcome, which can be any JSON and is stored without being searched. For an index `audit-trail` (a data stream needs
  `"data_stream": {}` beside `priority`):

  ```
  PUT /_index_template/audit-trail
  {
    "index_patterns": ["audit-trail"],
    "priority": 500,
    "template": {
      "mappings": {
        "properties": {
          "body": {
            "properties": {
              "params": {
                "type": "flattened",
                "ignore_above": 1024
              },
              "outcomeDetail": {
                "type": "object",
                "enabled": false
              }
            }
          }
        }
      }
    }
  }
  ```

- **The id of a document is the entry's number and hash.** Every chain begins at 1, so with the number alone the records of a second
  installation in the same index, or those after a restore from a backup, would be taken for ones that are there already.
- **Elasticsearch keeps one document for each entry in an index.** In a data stream that holds for the newest index behind it: a
  batch that is sent again after a rollover is there twice.
- **Adding a destination turns the chain on,** which is recorded and shown to whoever approves it. The chain cannot be turned off
  while there is a destination, also a paused one.
- **A destination gets what is recorded after it was added.** What was there before is not sent, unless somebody
  asks for it from a time on.
- **A message that is not on the chain has the number 0:** a test, and a GAP that only this destination gets.

### Delivery

- **At least once, in order, without a hole.** A destination moves on in the transaction that follows the receiver's answer. A
  batch that was not accepted is sent again as a whole.
- **For syslog, delivered means written to the connection.** Syslog has no acknowledgement. So a connection is used for one run
  and ended properly, because on one that was kept the first messages after the receiver went away would be lost
  without an error. What a receiver loses after that nobody knows, and the API says so (`delivery.confirmed` is false).
- **One sender for each destination,** by a lease of 60 seconds that is renewed before each batch, which is given up after 30. After
  a crash another replica goes on where the last answer was stored, and repeats at most one batch.
- **At most 200 entries or 1 MiB in a batch.** After a failure it begins with one message and doubles. So the entries before one that
  is refused arrive, and the refused one is known by its number.
- **An entry that is always refused is left out only by hand:** `POST /audit-destinations/{id}/skip` with its number. It works only
  for the entry that was refused alone and is next, it is recorded, and the destination gets a GAP in its place. An outage never offers it:
  the receiver's answer has to blame the content. That is 400, 413 or 422 from a webhook; 413, or 400 with the code 6, 12, 13 or 15,
  from Splunk; and 413, or an entry with the status 400, 413 or 422, from Elasticsearch, unless the type of the error is
  one that is known to be about the index. Elasticsearch can also answer 400 `illegal_argument_exception` when the index is the
  trouble, such as for an alias without a write index, and then leaving out is offered although the entry is good. Wrong
  credentials (401, 403), 404, 429, 5xx, a redirect and an answer that is not understood hold it up and are tried again.
- **What was sent can be sent again from a time on,** by hand: `audit-destination.resend`. Nobody can see from here what a
  receiver lost on its own side, above all over syslog.
  - The destination moves back to the first entry of that time and goes on from there, with the same numbers and hashes. It
    never moves forward: that would leave something out. A batch that is on its way then does not count.
  - It reaches as far back as the chain does, and the preview says when that may not be far enough: retention removed older
    entries, or the chain began later than the trail. A receiver that does not look at the numbers has the records twice.
    Entries from before the destination was added are sent too, and one that was left out is tried again.
  - Who approves it sees the address. When the destination is changed in the meantime, the request is refused. What the
    destination received since the request is sent again too, so there can be more entries than the request says.
  - What waits to be sent again is kept no longer than anything else that waits. So close to the end of retention an
    entry can be removed first, and the destination is told of a loss although it received the entry before.
  - New records wait until the old ones have arrived, so it is `GATE_INTEGRITY`: asking for months of them delays what
    happens next.
- **Its place in the trail, its failures and the time of the next attempt are a row in `audit_receiver`,**
  `feature:auditexport:<id>`. So retention waits for it, the audit delivery alert fires for it under its name, and there is no
  second alert system. A paused destination is waited for and alerted on like one that is down.
- **After `audit.delivery.max-unacknowledged-age` retention waits no longer,** in the chain as in the trail. What it removes
  then becomes an `AUDIT_GAP` record and a GAP message. The chain's own retention still counts, so what waits is lost after the
  later of the two. The API says when that is for each destination (`keptUntil`), because neither setting alone does.

### Where it may be sent

- **Private addresses are allowed,** because security tools stand there. Refused are loopback, link-local, multicast and
  unspecified addresses, and the metadata services of clouds, also when an IPv6 address has one of them in it. An address this machine
  has in the network is not refused.
- **What counts is the address that is connected to.** The socket itself checks it, for every connection. A name that stands for
  another address by then gets nothing. When a destination is saved, its host is checked too, so that a mistake shows at once.
- **A redirect is a refusal.** No proxy is used: behind one, nobody could check the address.
- **TLS always, with the certificate and the name checked.** There is no way to turn that off. A destination can trust its own
  certificate authority besides the well-known ones.

### Secrets

- **They are sealed with the installation's key,** bound to the destination, and are part of a key rotation. No answer, record,
  request for approval, log line or error has one in it, or the content of a record, or what a receiver answered.
- **The path and the query of an address are a secret too,** because for a webhook they often are the credential. Everybody, also
  who may change the destination, sees scheme, host and port, and whether there is a path. An address without a path keeps the
  stored one; one that ends with `/` after the host removes it.
- **Another host, port, path or certificate authority needs them again.** Otherwise somebody who may not know a secret could have it
  sent to a place of their own, and behind one gateway another path can be another application. An address without a path changes
  nothing about it. Any path that is entered counts as another one, the stored one too, so nobody can find out what it is.

### Who may

- **`audit:forward`,** a global permission in no built-in role: whoever has it can read every audit record at a place of their choice.
- **Every change is a described operation.** Changing, pausing, deleting, leaving out an entry and sending again carry `GATE_INTEGRITY`: they can
  hide what happens next, so a second person is asked under any approval policy. Adding one takes nothing away and is a
  change of access. A test is recorded and not held, because it goes where the records go already.

## Consequences

- **None can be added while a replica of an older release runs,** which the replica registry knows. One that joins later is not stopped.
- **During a rolling upgrade, or when an older replica joins later,** an older replica keeps the new rows of `audit_receiver`, waits for them and alerts on them by their id
  instead of their name. It does not send. When it purges the trail past the limit it notes a gap for a destination, although
  the chain still has the entries. Then no GAP is sent, only the `AUDIT_GAP` record stays.
- **After going back to an older release** nothing is sent. The trail waits up to the limit and the alert fires. **The chain does not
  wait:** a release that has a chain and knows no destinations removes entries by age alone, and notes nothing. This release sees
  it by the number. When the first entry left is not the one after the last delivered and no loss is noted, it notes one, with its
  alert and its `AUDIT_GAP` record, and the destination gets a GAP before anything else. Its beginning is the time of the last record
  the destination has, or when it was added if that record is gone too, so it can say more than is missing. The same holds when a
  replica started with the feature off and removed the note. When a loss is noted and an older release then removes more, the GAP
  names the first part only, and the numbers show the rest.
- With a destination there is always a chain, with its cost (ADR-0306).
- An installation that reaches its security tools only through a proxy cannot use this directly.

- Tried against rsyslog 8.2504 (a message of 60 kB, a certificate that is not trusted) and Elasticsearch 9.6 (a key that can only
  create documents, batches sent twice). Not tried against a real Splunk: format, address and answers follow its documentation. A token
  with indexer acknowledgment is refused there, because it wants a channel in every request.

## Alternatives considered

- **Sending the trail without the chain.** Messages would have no number and hash, and a receiver could not see a hole.
- **Routes and alerts of its own.** The delivery alert exists and goes where alerts go.
- **Keeping connections between runs.** It saves a handshake and loses messages over syslog.
- **Leaving out a refused entry after some attempts.** A receiver that is set up wrongly would lose the whole trail that way.
- **A list of allowed exceptions for addresses.** Nobody has needed one yet, and it would be a way around the check.
