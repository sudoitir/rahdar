import type { ReactNode } from 'react';

import { Snippet } from '../../ui/RemedyBlock.tsx';
import { Section } from '../../ui/Section.tsx';
import classes from './Destinations.module.css';
import { splunkSearch } from './destinations.ts';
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

/** Every action has parameters of its own, and one field cannot have two types: the first record would decide. */
const indexTemplate = (index: string) => `PUT /_index_template/${index}
{
  "index_patterns": [${JSON.stringify(index)}],
  "priority": 500,
  "template": { "mappings": { "properties": {
    "body": { "properties": {
      "params": {
        "type": "flattened",
        "ignore_above": 1024
      },
      "outcomeDetail": {
        "type": "object",
        "enabled": false
      }
    } }
  } } }
}`;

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

type SetupProps = Readonly<{ kind: Kind; index: string; sourceType: string }>;

function Steps({ kind, index, sourceType }: SetupProps) {
  const name = index.trim() || 'audit-trail';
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
            <p>
              Let it accept messages of 64 KiB. Many receivers cut them at 8 KiB. In rsyslog, which needs the package
              rsyslog-gnutls:
            </p>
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
            Answer 401 when it does not match. Answer 400, 413 or 422 only if you can never take an entry: it is then
            offered to be left out.
          </li>
          <li>
            An entry can arrive twice. Drop it when its <code>seq</code> and <code>hash</code> are there already.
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
            <Snippet code={splunkSearch(sourceType)} label="Search for the records" />
          </li>
        </>
      );
    case 'ELASTIC':
      return (
        <>
          <li>Choose the name of a new index or data stream that receives nothing else.</li>
          <li>
            <p>
              Create its index template <strong>before the first record</strong>. Without it, records whose parameters
              differ are refused:
            </p>
            <Snippet code={indexTemplate(name)} label="Request for the index template" />
            <p>
              For a data stream, add <code>{'"data_stream": {}'}</code> beside <code>&quot;priority&quot;</code>.
            </p>
          </li>
          <li>
            <p>Create an API key that can create the index and add documents, but change none:</p>
            <Snippet code={apiKey(name)} label="Request for an API key" />
          </li>
          <li>
            Enter the value named <code>encoded</code> of the answer as the API key.
          </li>
        </>
      );
  }
}

/** What to do in the tool itself, beside the form. */
export function Setup(props: SetupProps) {
  return (
    <aside className={classes.other} aria-label="On the other side">
      <Section title="On the other side">
        <ol className={classes.steps}>
          <Steps {...props} />
        </ol>
      </Section>
    </aside>
  );
}
