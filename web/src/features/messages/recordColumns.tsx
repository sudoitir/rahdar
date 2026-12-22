import { VisuallyHidden } from '@mantine/core';

import { AUTO, localZone, zoneSuffix } from '../../kernel/time/timezone.ts';
import { absoluteLabel, clockLabel, serverNow } from '../../kernel/time/time.ts';
import { MiddleTruncate, type Column } from '../../ui/table/index.ts';
import type { MessageSummaryView } from './api.ts';
import { NoKey } from './cells.tsx';
import { writtenLabel } from './partitionBrowse.ts';
import { bodyOf, fieldsOf, isInstant, restOf, type SharedField } from './recordFields.ts';
import classes from './Records.module.css';

/** What a row says of its body past the columns: how many more fields, "6+" when the list holds only the start of it. */
function restWords(m: MessageSummaryView, shared: readonly SharedField[]): string {
  if (m.tombstone) return 'Tombstone (no value)';
  const { text, cut } = bodyOf(m);
  // An empty body and one the server withholds arrive alike; the open message says which it is.
  if (text === null) return 'No body shown';
  if (fieldsOf(m).length === 0) return text + (cut ? '…' : '');
  const more = restOf(m, shared).length;
  if (more === 0) return cut ? 'Cut short' : '';
  return `${more}${cut ? '+' : ''}`;
}

function Rest({ record: m, shared }: Readonly<{ record: MessageSummaryView; shared: readonly SharedField[] }>) {
  const { text, cut } = bodyOf(m);
  if (text !== null && !m.tombstone && fieldsOf(m).length === 0) {
    return (
      <span className={classes.mono}>
        <span>{text}</span>
        {cut ? (
          <>
            <span aria-hidden>…</span>
            <VisuallyHidden component="span">(cut short)</VisuallyHidden>
          </>
        ) : null}
      </span>
    );
  }
  const names = m.tombstone ? [] : restOf(m, shared).map((f) => f.path);
  return (
    <span className={classes.dim} title={names.join('\n') || undefined}>
      {restWords(m, shared)}
    </span>
  );
}

/** One field of the bodies as a column: its name once at the head, its values under each other. */
const fieldColumn = (field: SharedField, index: number): Column<MessageSummaryView> => {
  const valueOf = (m: MessageSummaryView) => {
    const value = fieldsOf(m).find((f) => f.path === field.path)?.value;
    if (value !== undefined) return isInstant(value) ? clockLabel(value) : value;
    // The list may have stopped before the field, so its absence is not known.
    return bodyOf(m).cut ? '…' : '';
  };
  return {
    id: `field:${field.path}`,
    header: field.name,
    description: field.path,
    accessor: valueOf,
    kind: field.numeric ? 'number' : 'status',
    priority: index < 3 ? 'high' : 'low',
    max: 24,
  };
};

function timeColumn(zone: string, log: boolean): Column<MessageSummaryView> {
  const header = log ? 'Written' : 'Enqueued';
  return {
    id: 'time',
    header,
    short: `${header} ${zoneSuffix(serverNow())}`,
    description: `When the broker ${log ? 'wrote the record' : 'took the message'}, in ${zone === AUTO ? localZone() : zone}`,
    accessor: (m) => writtenLabel(m.timestamp, clockLabel),
    cell: (m) => (
      <span title={m.timestamp ? absoluteLabel(m.timestamp) : undefined}>{writtenLabel(m.timestamp, clockLabel)}</span>
    ),
    kind: 'time',
    priority: 'essential',
  };
}

const KEY: Column<MessageSummaryView> = {
  id: 'key',
  header: 'Key',
  description: 'The record key; base64 where it is not text',
  accessor: (m) => m.key ?? '',
  cell: (m) => (m.key == null ? <NoKey /> : <span className={classes.id}>{m.key}</span>),
  kind: 'code',
  priority: 'essential',
  grow: false,
  min: 10,
  max: 24,
};

/** The partition stands before the offset in one column, because an offset says nothing without it. */
const placeColumn = (partitions: boolean): Column<MessageSummaryView> => ({
  id: 'offset',
  header: partitions ? 'Partition, offset' : 'Offset',
  short: partitions ? 'Part. Offset' : undefined,
  accessor: (m) => (partitions ? `${m.partition} ${m.position}` : m.position),
  cell: (m) => (
    <span className={classes.place}>
      {partitions ? (
        <>
          <b>{m.partition}</b>{' '}
        </>
      ) : null}
      {m.position}
    </span>
  ),
  kind: 'code',
  priority: 'high',
  grow: false,
  min: 10.5,
  max: 24,
});

const ID: Column<MessageSummaryView> = {
  id: 'position',
  header: 'Message ID',
  accessor: (m) => m.position,
  cell: (m) => (
    <span className={classes.id}>
      <MiddleTruncate text={m.position} />
    </span>
  ),
  kind: 'identifier',
  priority: 'essential',
  grow: false,
  max: 24,
};

const SIZE: Column<MessageSummaryView> = {
  id: 'size',
  header: 'Bytes',
  accessor: (m) => m.size,
  kind: 'number',
  priority: 'low',
};

const LOG_FACTS: Column<MessageSummaryView>[] = [
  { id: 'headers', header: 'Headers', accessor: (m) => m.headerCount, kind: 'number', priority: 'low' },
  SIZE,
];

const QUEUE_FACTS: Column<MessageSummaryView>[] = [
  { id: 'priority', header: 'Priority', accessor: (m) => m.priority, kind: 'number', priority: 'low' },
  { id: 'durable', header: 'Durable', accessor: (m) => (m.durable ? 'yes' : 'no'), kind: 'status', priority: 'low' },
  { id: 'props', header: 'Properties', accessor: (m) => m.propertyCount, kind: 'number', priority: 'low' },
  SIZE,
];

/**
 * The records of a log or the messages of a queue: when, which, where it lies, and the fields the bodies share, a column
 * each. A field with no room is hidden and counted like any column, and the last column says how many more a body holds.
 */
export function recordColumns({
  zone,
  log,
  partitions,
  beside,
  shared,
}: {
  zone: string;
  /** Records of a log, with a key and an offset; a queue's messages have an id. */
  log: boolean;
  /** The rows are of several partitions. */
  partitions: boolean;
  /** One is open beside the list, which says its own size and headers: the list gives the room to the bodies. */
  beside: boolean;
  shared: readonly SharedField[];
}): Column<MessageSummaryView>[] {
  const facts = log ? LOG_FACTS : QUEUE_FACTS;
  return [
    timeColumn(zone, log),
    ...(log ? [KEY, placeColumn(partitions)] : [ID]),
    ...shared.map((field, index) => fieldColumn(field, index)),
    {
      id: 'body',
      header: shared.length > 0 ? 'More' : 'Body',
      description:
        shared.length > 0 ? 'How many more fields each body holds, at least where it says +' : 'The start of each body',
      accessor: (m) => restWords(m, shared),
      cell: (m) => <Rest record={m} shared={shared} />,
      kind: 'text',
      priority: 'essential',
      min: 4,
      max: 200,
    },
    ...(beside ? [] : facts),
  ];
}
