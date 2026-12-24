import type { ReactNode } from 'react';

import { Snippet } from '../../ui/RemedyBlock.tsx';
import { Section } from '../../ui/Section.tsx';
import classes from './Destinations.module.css';
import type { Kind } from './destinationsApi.ts';

const Path = ({ children }: Readonly<{ children: ReactNode }>) => <strong>{children}</strong>;

const RSYSLOG = `global(
  maxMessageSize="64k"
  DefaultNetstreamDriver="gtls"
  DefaultNetstreamDriverCAFile="/tls/ca.pem"
  DefaultNetstreamDriverCertFile="/tls/host.pem"
  DefaultNetstreamDriverKeyFile="/tls/host.key"
)
module(
  load="imtcp"
  StreamDriver.Name="gtls"
  StreamDriver.Mode="1"
  StreamDriver.AuthMode="anon"
)
input(type="imtcp" port="6514")`;

const SIGNATURE = `# Python
header = request.headers["X-Audit-Signature"]
parts = dict(
    p.split("=", 1) for p in header.split(",")
)
t, v1 = parts["t"], parts["v1"]
expected = hmac.new(
    signing_key.encode(),
    t.encode() + b"." + request.body,
    "sha256",
).hexdigest()
ok = (hmac.compare_digest(v1, expected)
      and abs(time.time() - int(t)) < 300)`;

const apiKey = (index: string) => `POST /_security/api_key
{
  "name": "audit-trail",
  "role_descriptors": {
    "audit-writer": {
      "indices": [{
        "names": [${JSON.stringify(index)}],
        "privileges": [
          "create_doc", "auto_configure"
        ]
      }]
    }
  }
}`;

function Steps({ kind, index }: Readonly<{ kind: Kind; index: string }>) {
  switch (kind) {
    case 'SYSLOG':
      return (
        <>
          <li>
            Let it listen for syslog over TLS, usually on port 6514. The messages are RFC 5424, each with its length in
            front.
          </li>
          <li>Its certificate has to name the host you enter here. A client certificate is not sent.</li>
          <li>
            <p>Let it accept messages of 64 KiB. Many receivers cut them at 8 KiB. In rsyslog, for example:</p>
            <Snippet code={RSYSLOG} label="Example for rsyslog" />
          </li>
        </>
      );
    case 'WEBHOOK':
      return (
        <>
          <li>It gets a POST with a JSON array of entries. Answer with 2xx once they are stored, within 30 seconds.</li>
          <li>
            <p>Check the signature with the same signing key, over the body as it arrived:</p>
            <Snippet code={SIGNATURE} label="How to check the signature" />
          </li>
          <li>
            An entry can arrive twice. Drop it by its <code>seq</code>, except 0, which a test or a gap has.
          </li>
        </>
      );
    case 'SPLUNK_HEC':
      return (
        <>
          <li>
            Open <Path>Settings, Data inputs, HTTP Event Collector</Path>. In <Path>Global Settings</Path>, enable all
            tokens and SSL.
          </li>
          <li>
            Create a token with <Path>New Token</Path> and choose its index. Leave indexer acknowledgment off.
          </li>
          <li>
            <p>
              Enter the address with its port, usually 8088. Splunk Cloud has one of its own that begins with
              http-inputs.
            </p>
          </li>
          <li>
            <p>Later, find the records with:</p>
            <Snippet code={'sourcetype="artemis:audit"'} label="Search for the records" />
          </li>
        </>
      );
    case 'ELASTIC':
      return (
        <>
          <li>
            Choose an index or data stream that receives nothing else. The key below lets it be made with the first
            record.
          </li>
          <li>
            <p>Create an API key that can add documents and change none:</p>
            <Snippet code={apiKey(index.trim() || 'audit-trail')} label="Request for an API key" />
          </li>
          <li>
            Enter the value named <code>encoded</code> of the answer as the API key.
          </li>
        </>
      );
  }
}

/** What to do in the tool itself, beside the form. */
export function Setup({ kind, index }: Readonly<{ kind: Kind; index: string }>) {
  return (
    <aside className={classes.other} aria-label="On the other side">
      <Section title="On the other side">
        <ol className={classes.steps}>
          <Steps kind={kind} index={index} />
        </ol>
      </Section>
    </aside>
  );
}
