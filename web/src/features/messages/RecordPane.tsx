import type { ReactNode } from 'react';
import { Button } from '@mantine/core';

import { count } from '../../kernel/lanes/readings.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { DetailHead } from '../../ui/DetailHead.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { looseJson } from '../../ui/looseJson.ts';
import { RedactionMarks, WithheldNotice } from '../../ui/RedactedValue.tsx';
import { redactionsAt } from '../../ui/redactions.ts';
import { PaneMenu } from '../resources/index.ts';
import { useMessageDetail, type ListedOn, type MessageDetailView, type MessageSummaryView } from './api.ts';
import { writtenLabel } from './partitionBrowse.ts';
import { bodyOf } from './recordFields.ts';
import classes from './Records.module.css';

/** A longer body is read in the record's own drawer; the pane lays out this much. */
const WHOLE = 65_536;

/** What a queue's message has when nobody set another. */
const USUAL_PRIORITY = 4;

type Fact = [name: string, value: string];

/** A body laid out when it is JSON, as it is when it is not. */
function BodyText({ text, cut }: Readonly<{ text: string; cut: boolean }>) {
  const lines = looseJson(text, cut);
  return (
    <pre className={classes.body} role="group" aria-label="Body text">
      {lines
        ? lines.map((line, i) => (
            // The lines are the text itself, in order: their place is their identity.
            <div key={i} style={{ paddingInlineStart: `${line.indent * 2}ch` }}>
              {line.parts.map((part, n) => (
                <span key={n} data-kind={part.kind}>
                  {part.text}
                </span>
              ))}
            </div>
          ))
        : text + (cut ? '…' : '')}
    </pre>
  );
}

/** The headers of a record, or the properties of a queue's message: the same thing under its system's name for it. */
function carriedBy(record: MessageSummaryView, detail: MessageDetailView | undefined): Fact[] {
  if (record.headers) return record.headers.map((h) => [h.name, h.masked ? 'Masked' : h.value]);
  if (!detail) return [];
  const all = [
    detail.stringProperties,
    detail.intProperties,
    detail.longProperties,
    detail.doubleProperties,
    detail.booleanProperties,
  ].flatMap((group) => Object.entries(group ?? {}));
  const masked = (name: string) => redactionsAt(detail.redactions, 'PROPERTY', name).some((r) => !r.clear);
  return all
    .map(([name, value]): Fact => [name, masked(name) ? 'Masked' : String(value)])
    .sort(([a], [b]) => a.localeCompare(b));
}

/** What a queue's message says of itself, only where it is not as usual. */
function envelopeOf(m: MessageSummaryView): Fact[] {
  const facts: [string, string | null | undefined | false][] = [
    ['Durable', m.durable === false && 'No'],
    ['Priority', m.priority != null && m.priority !== USUAL_PRIORITY && String(m.priority)],
    ['Expires', m.expiration != null && m.expiration > 0 && absoluteLabel(m.expiration)],
    ['Correlation ID', m.correlationId],
    ['Group', m.groupId],
  ];
  return facts.filter((fact): fact is Fact => Boolean(fact[1]));
}

function Facts({ title, facts }: Readonly<{ title?: string; facts: Fact[] }>) {
  if (facts.length === 0) return null;
  return (
    <>
      {title ? <h3 className={classes.part}>{title}</h3> : null}
      <dl className={classes.headers}>
        {facts.map(([name, value]) => (
          <div key={name}>
            <dt>{name}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
    </>
  );
}

const bytes = (n: number) => `${count(n)} ${n === 1 ? 'byte' : 'bytes'}`;

/** The body, as much of it as was read, and how much that is. */
function Body({ record: r, detail }: Readonly<{ record: MessageSummaryView; detail: MessageDetailView | undefined }>) {
  const listed = bodyOf(r);
  const decoded = r.decoded?.record != null;
  // The list has the start of a long body; the record itself has the rest of it.
  const read = decoded ? undefined : detail;
  const binary = read?.bodyEncoding === 'BASE64';
  const text = read ? (read.body ?? null) : listed.text;
  const cut = read ? read.bodyTruncated : listed.cut;
  const held = new TextEncoder().encode(text ?? '').length;
  const log = r.partition != null || r.headers != null;
  // A queue's size counts the properties too, so it is not how long the body is.
  const whole = log && !decoded ? ` of ${bytes(r.size)}` : ' bytes';
  let size = bytes(log && !decoded ? r.size : held);
  if (cut) size = log && !decoded ? `first ${count(held)}${whole}` : `first ${bytes(held)}`;
  const withheld = read?.withheld ?? [];
  const marks = redactionsAt((read ?? r).redactions ?? [], 'BODY');

  let shown: ReactNode;
  if (r.tombstone) shown = <p className={classes.dim}>No body: this record deletes its key.</p>;
  else if (withheld.length > 0) shown = <WithheldNotice withheld={withheld} />;
  else if (binary) shown = <p className={classes.dim}>Not text. Details shows the bytes.</p>;
  else if (text === null || text === '') shown = <p className={classes.dim}>{read ? 'Empty.' : 'No body shown.'}</p>;
  else shown = <BodyText text={text} cut={cut} />;

  return (
    <>
      <h3 className={classes.part}>
        Body
        {text && !binary ? <span>{size}</span> : null}
      </h3>
      <div className={classes.marks}>
        <RedactionMarks redactions={marks} />
      </div>
      {shown}
    </>
  );
}

/**
 * The open record beside the list: where it lies, its headers, its body. It shows what the list holds at once, and reads
 * the record itself for what the list does not hold: the rest of a body, and the properties of a queue's message.
 */
export function RecordPane({
  source,
  record: r,
  actions,
  onHold,
  onWhole,
  onClose,
}: Readonly<{
  source: {
    clusterId: string;
    subscriptionName: string;
    node?: string;
    filter?: string;
    partition?: number;
    listedOn?: ListedOn;
  };
  record: MessageSummaryView;
  /** The items of the record's menu. */
  actions: ReactNode;
  /** Its menu opened or closed: while it is open the pane stays on this record. */
  onHold: (held: boolean) => void;
  /** Opens everything the record carries, with its body as text, tree or bytes. */
  onWhole: () => void;
  onClose: () => void;
}>) {
  const { clusterId, subscriptionName, node, filter, partition, listedOn } = source;
  const queue = partition === undefined;
  const wanted = (queue || bodyOf(r).cut) && r.size <= WHOLE;
  const read = useMessageDetail(
    clusterId,
    subscriptionName,
    wanted ? r.position : null,
    node,
    filter,
    partition,
    undefined,
    listedOn,
  );
  const detail = wanted ? read.data : undefined;
  // A queue's message is looked for on the page that listed it, and those ahead of it may have been taken since.
  const gone = wanted && queue && read.isError && read.error.status === 404;
  const title = queue ? r.position : (r.key ?? 'No key');
  return (
    <>
      <DetailHead
        title={title}
        closeLabel={`Close ${title}`}
        onClose={onClose}
        meta={
          <>
            {r.partition == null ? null : <span>Partition {r.partition}</span>}
            {queue ? null : <span>Offset {r.position}</span>}
            <span>{writtenLabel(r.timestamp, absoluteLabel)}</span>
          </>
        }
        actions={
          <>
            <Button size="xs" variant="default" onClick={onWhole}>
              Details
            </Button>
            <PaneMenu name={title} onHold={onHold}>
              {actions}
            </PaneMenu>
          </>
        }
      />
      <div className={classes.marks}>
        <RedactionMarks redactions={redactionsAt(r.redactions ?? [], 'HEADER', 'key')} />
      </div>
      {queue ? <Facts facts={envelopeOf(r)} /> : null}
      {gone ? (
        <p className={classes.dim} role="status">
          Its properties could not be read: it was consumed, or it moved to an earlier page. Refresh the list to find
          it.
        </p>
      ) : wanted && read.isError ? (
        <ErrorState variant="inline" error={read.error} onRetry={() => void read.refetch()} />
      ) : null}
      <Facts title={queue ? 'Properties' : 'Headers'} facts={carriedBy(r, detail)} />
      {queue && !wanted && r.propertyCount > 0 ? (
        <>
          <h3 className={classes.part}>Properties</h3>
          <p className={classes.dim}>
            {r.propertyCount === 1 ? '1 property' : `${count(r.propertyCount)} properties`}, not read with a message
            this large. Details shows {r.propertyCount === 1 ? 'it' : 'them'}.
          </p>
        </>
      ) : null}
      <Body record={r} detail={detail} />
    </>
  );
}

/** The address names a record the list does not hold: it is said, and the record is read by itself. */
export function RecordElsewhere({
  title,
  onWhole,
  onClose,
}: Readonly<{ title: string; onWhole: () => void; onClose: () => void }>) {
  return (
    <DetailHead
      title={title}
      closeLabel={`Close ${title}`}
      onClose={onClose}
      meta={<span>Not in this list</span>}
      actions={
        <Button size="xs" variant="default" onClick={onWhole}>
          Details
        </Button>
      }
    />
  );
}
