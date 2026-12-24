---
title: Audit destinations
seoTitle: "Send the audit trail to syslog, Splunk or Elasticsearch | Rahdar"
description: "Send every audit record to your security tools: syslog over TLS, a signed webhook, Splunk or Elasticsearch. See how far behind each is and act before anything is lost."
---

# Audit destinations

An audit destination receives every new audit record: syslog over TLS, a webhook, Splunk or Elasticsearch. The copy stands where nobody
who administers this installation can change it.

You find them under **Administration → Destinations**. There can be 20.

## Who may {#who-may}

Everything on this page needs `audit:forward` for the whole installation. No built-in role names it, so add it to a role under
**Administration → Roles**. Give it with care: whoever has it can send every audit record to a place of their choice.

With any [approval policy](./approvals.md), a second person has to approve a change, a pause, a deletion, an entry that is left out and sending again.

## Add one {#add}

After an upgrade, wait until every instance runs the new release. Then choose **Add a destination** and the kind. The form shows beside it
what the tool itself needs.

- **It gets what is recorded from then on.** Older records are not sent.
- **It turns the [audit chain](./audit-integrity.md) on,** because destinations receive the entries of the chain. The chain cannot be turned off
  while there is a destination, also a paused one.
- **A test record is sent at once,** and the page says whether it arrived. **Send a test** does the same later.

Connections use TLS, and the certificate is always checked. When a private authority signed it, paste the certificate of that authority. A private key is refused there.
Addresses in your own network are allowed. Loopback, link-local and multicast addresses are not. A proxy is not used and
a redirect is not followed.

### Syslog over TLS {#syslog}

Messages follow RFC 5424 and have their length in front (RFC 5425). The usual port is 6514. Let the receiver accept messages of 64 KiB: many
cut them at 8 KiB. A client certificate is not sent. The example for rsyslog in the form needs the package `rsyslog-gnutls`.

Syslog has no confirmation. So for syslog, **up to date means written to the connection**. What the receiver loses after that, nobody knows.

### Webhook {#webhook}

Each request is a POST with a JSON array of up to 200 entries. Answer with 2xx once they are stored, within 30 seconds.

| Header | Content |
| --- | --- |
| `X-Audit-Delivery` | The numbers of the first and the last entry, such as `4711-4750` |
| `X-Audit-Signature` | `t=<unix seconds>,v1=<hex>`, where `v1` is the HMAC-SHA256 of `t`, a dot and the body, with the signing key |

Compute the signature over the body as it arrived, compare it in constant time, and refuse a `t` that is too old. Answer
400, 413 or 422 only when you can never take an entry because of what is in it, and 401 when the signature is wrong.

### Splunk {#splunk}

1. Open **Settings → Data inputs → HTTP Event Collector**. In **Global Settings**, enable all tokens and SSL.
2. Create a token with **New Token** and choose its index. Leave indexer acknowledgment off.
3. Enter the address of the server with its port, usually 8088, and the token.

Find the records with `sourcetype="rahdar:audit"`. If your searches need another source type, enter it under **How events look**. The page of a
destination shows the one it has.

### Elasticsearch {#elasticsearch}

Use a new index or data stream that receives nothing else, and do these steps **before the first record**:

1. Create an index template with the name of your index:

   ```json
   PUT /_index_template/audit-trail
   {
     "index_patterns": ["audit-trail"],
     "priority": 500,
     "template": {
       "mappings": {
         "properties": {
           "body": {
             "properties": {
               "params": { "type": "flattened", "ignore_above": 1024 },
               "outcomeDetail": { "type": "object", "enabled": false }
             }
           }
         }
       }
     }
   }
   ```

   For a data stream, add `"data_stream": {}` beside `"priority"`.
2. Create an API key with `create_doc` for the index, and with `auto_configure` when the index is to be made with the first record.
3. Enter the value named `encoded` as the API key. A user name and password work too.

The template is needed because every action has parameters of its own. Without it, Elasticsearch takes the type of a field from the first
record and refuses later ones whose parameters differ. Then delivery stops.

The id of a document is the number and the hash of its entry, so an entry that is sent twice is stored once. A data stream may hold it twice
when a rollover came in between.

## What arrives {#what-arrives}

| Field | Content |
| --- | --- |
| `seq` | The number of the entry. They follow each other without a hole |
| `kind` | `EVENT` for an audit record, `GAP` when records are missing, `ANCHOR` for the start of the chain |
| `ts` | When the record was written |
| `eventId` | The id of the audit record |
| `hash`, `prevHash` | The hash of this entry and of the one before |
| `body` | The audit record |

In syslog, `seq`, `hash` and `prev` are structured data, and the message is the `body`. It begins with a byte order mark (`EF BB BF`)
before the JSON, as RFC 5424 asks for UTF-8. Remove it before you parse the JSON.

An entry can arrive twice, never out of order. Drop it when its `seq` and `hash` are there already: the number alone is not enough,
because every chain begins at 1. A test and a gap that only this destination gets have the number 0.

## See whether it is up to date {#up-to-date}

The list begins with what is behind. For each destination it says how many entries wait, since when, why, and when the first of them is lost.

Nothing is left out by itself. What cannot be delivered is tried again, and what comes after it waits.

### When records are lost {#loss}

Entries that wait are kept until both of these have passed:

- the retention of the audit chain, 90 days by default, under **Administration → Data**
- **Longest an unacknowledged event is kept**, 30 days by default, in the settings under **Audit delivery**

After that, retention may delete them. The destination then gets a `GAP` message that says from when to when records are missing, and the audit trail
here gets a record of it. You hear of it early: the alert rule **Audit delivery**, which every installation begins with, fires
when a destination is more than an hour behind. Send it to a [notification channel](./alert-delivery.md).

### When it refuses an entry {#refused}

When a tool refuses an entry for what is in it, the page names its number. First look at the tool: a mapping that does not fit
or a limit on the size refuses others too.

A wrong token, too many requests or a tool that is down is not about an entry. The page then says what to do, everything is tried again, and
nothing can be left out.

If it can never take this one, choose **Leave entry … out…** and hold the button. The destination gets a `GAP` message in its place, and
everything after it arrives. The record stays in the audit trail here.

## Change, pause, delete {#change}

- **Secrets are never shown again,** nor is the path of an address, which often is one. An empty field keeps what is stored.
- **Another host, port, path or certificate needs them again,** so that nobody sends a secret they do not know to a place of their own.
  Any path you enter counts as another one, also the stored one, and so does a `/` that removes it. Leave the path out to keep it.
- **A paused destination** gets nothing and is waited for like one that is down. Records can be lost in the same way.
- **A deleted one** gets no more records, not even those that wait. What it has stays there.

## Send records again {#send-again}

When a tool has lost records on its own side, for example after a restore, open the destination and choose **Send again from a date…** under
**Delivery**. Enter the time from which on they are missing. Before you confirm, the dialog says how many entries that is and from when the first
one is. Then hold the button.

- **They arrive with the same numbers and hashes.** A tool that compares both keeps each once, as Elasticsearch does outside a rollover.
  One that does not has them twice.
- **New records wait until the old ones have arrived.** For a long time back that can take a while, and the alert **Audit delivery** can fire until then.
- **It reaches as far back as the audit chain does.** The dialog says when there may have been older records: retention removed them from
  the chain, or the chain began later than the time you chose. The audit trail itself can go back further.
- **Only what it has received already is sent again.** What still waits arrives anyway.

## When something goes wrong {#when-something-goes-wrong}

**"The certificate is not trusted, or is for another host".** The certificate has to name the host you entered. Add the certificate of a private
authority to the destination.

**"The receiver could not be reached".** Check host, port and firewall from the machine the console runs on.

**"The receiver answered 401" or "403".** The token, key or password is wrong, or may not write there.

**"An entry was refused with status 400", from Elasticsearch.** The mapping of the index does not fit. An index that exists keeps its mapping, so
replace it by a new one: create the [index template](#elasticsearch) for a new name, and a key that may write there, then enter both under
**Edit**. What already arrived stays in the old index.

**"The upgrade is not finished".** An instance still runs an older release. Upgrade it first.

**"Waiting for the audit chain".** New records have no entry yet. Look under **Administration → Integrity**.
