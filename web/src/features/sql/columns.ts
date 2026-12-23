import { createElement } from 'react';
import { subscriptionLabel } from '../../kernel/api/resourceId.ts';

import type { Column } from '../../ui/table/index.ts';
import type { SearchRow, SearchSystem } from './api.ts';
import { ClusterCell, SearchSourceBadge, SummaryCell } from './cells.tsx';
import { COLUMN_LABELS, searchSourceWord } from './resultColumns.ts';
import { timeZoneOf, zoneName, type SearchZone } from './scopeLabels.ts';
import { formatNumber } from '../../ui/number.ts';

/** The prefix of a property column the inspector's "Add as column" adds: `props.<name>`. */
export const PROPERTY_PREFIX = 'props.';

/** An instant to the second in the search's zone, with the day: "19 Dec 10:00:05". */
export function instantLabel(at: number | null | undefined, zone: SearchZone): string {
  if (!at) return '—';
  const date = new Date(at);
  const parts = new Intl.DateTimeFormat('en-GB', {
    day: 'numeric',
    month: 'short',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
    timeZone: timeZoneOf(zone),
  }).formatToParts(date);
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? '';
  return `${get('day')} ${get('month')} ${get('hour')}:${get('minute')}:${get('second')}`;
}

/**
 * The first line of a body, which is what the Summary column shows. A record without the schema id its topic is meant to
 * carry is still a text to read; the inspector says that it is not decoded.
 */
export function summaryOf(r: SearchRow): string {
  if (r.decoded?.reason && !(r.decoded.reason === 'no-schema-id' && r.body)) return `Not decoded: ${r.decoded.reason}`;
  return (r.body ?? '').split('\n', 1)[0] ?? '';
}

/** A Kafka record's key: shown beside other systems' rows too, where it is blank, once a Kafka cluster is in scope. */
const KEY_COLUMN: Column<SearchRow> = {
  id: 'key',
  header: COLUMN_LABELS.key,
  accessor: (r) => r.ext?.kafka?.key ?? '',
  kind: 'identifier',
  priority: 'high',
};

/** The columns every system adds on its own, shown only when every cluster in the result is that system. */
function systemColumns(system: SearchSystem): Column<SearchRow>[] {
  switch (system) {
    case 'kafka':
      return [
        KEY_COLUMN,
        {
          id: 'partition',
          header: COLUMN_LABELS.partition,
          short: 'Part.',
          accessor: (r) => r.ext?.kafka?.partition ?? '',
          kind: 'number',
          priority: 'low',
        },
        {
          id: 'offset',
          header: COLUMN_LABELS.offset,
          accessor: (r) => (r.ext?.kafka ? formatNumber(r.ext.kafka.offset) : ''),
          kind: 'number',
          priority: 'low',
        },
      ];
    case 'rabbitmq':
      return [
        {
          id: 'routingKey',
          header: COLUMN_LABELS.routingKey,
          accessor: (r) => r.ext?.rabbitmq?.routingKey ?? '',
          kind: 'identifier',
          priority: 'high',
        },
        {
          id: 'exchange',
          header: COLUMN_LABELS.exchange,
          accessor: (r) => r.ext?.rabbitmq?.exchange ?? '',
          kind: 'identifier',
          priority: 'low',
        },
      ];
    case 'artemis':
    case 'activemq':
      return [
        {
          id: 'priority',
          header: COLUMN_LABELS.priority,
          accessor: (r) => r.priority ?? '',
          kind: 'number',
          priority: 'low',
        },
        {
          id: 'type',
          header: COLUMN_LABELS.type,
          accessor: (r) => r.jmsType ?? '',
          kind: 'text',
          priority: 'low',
          min: 8,
        },
      ];
  }
}

/** A property the operator added as a column, read from the row's properties. */
function propertyColumn(name: string): Column<SearchRow> {
  return {
    id: `${PROPERTY_PREFIX}${name}`,
    header: name,
    accessor: (r) => {
      const value = r.properties?.[name];
      if (value === undefined || value === null) return '';
      return typeof value === 'object' ? JSON.stringify(value) : String(value);
    },
    kind: 'text',
    priority: 'high',
  };
}

/**
 * Every column the search grid can show, in its default order (design 2.5). Time and Cluster lead and are never
 * hidden; the subscription and the summary of the body follow; a system's own columns appear only when every cluster
 * in the result is that system; where the row came from is last, and the first to go when the inspector narrows the
 * grid. The time is in the search's zone, which the header states, so a view builds the columns again when it changes.
 *
 * Priority 0 is `essential`, 1 and 2 are `high`, 3 is `low`.
 */
export function searchColumns({
  zone,
  systems,
  added = [],
  typed = true,
}: Readonly<{
  /** Whether any row carries a message type: an all-blank Type column says nothing, so it is left out. */
  typed?: boolean;
  zone: SearchZone;
  /** The systems of the clusters in the result. */
  systems: ReadonlySet<SearchSystem>;
  /** Property names added as columns. */
  added?: readonly string[];
}>): Column<SearchRow>[] {
  const only = systems.size === 1 ? [...systems][0] : undefined;
  return [
    {
      id: 'time',
      header: COLUMN_LABELS.time,
      accessor: (r) => instantLabel(r.timestamp, zone),
      cell: (r) =>
        r.timestamp
          ? instantLabel(r.timestamp, zone)
          : createElement('span', { 'aria-label': 'No timestamp', title: 'No timestamp' }, '—'),
      sortKey: 'time',
      description: `When the message was enqueued, in ${zoneName(zone)}`,
      kind: 'time',
      priority: 'essential',
    },
    {
      id: 'cluster',
      header: COLUMN_LABELS.cluster,
      accessor: (r) => r.clusterName,
      cell: (r) => createElement(ClusterCell, { row: r }),
      kind: 'identifier',
      priority: 'essential',
    },
    {
      id: 'subscription',
      header: COLUMN_LABELS.subscription,
      accessor: (r) => subscriptionLabel(r.subscription ?? ''),
      kind: 'identifier',
      priority: 'high',
    },
    {
      id: 'summary',
      header: COLUMN_LABELS.summary,
      accessor: summaryOf,
      cell: (r) => createElement(SummaryCell, { row: r, text: summaryOf(r) }),
      kind: 'code',
      // Room for a readable start of the body and its "truncated" mark: a narrower grid drops a low column first.
      min: 28,
      priority: 'high',
    },
    ...(only ? systemColumns(only).filter((c) => typed || c.id !== 'type') : []),
    ...(!only && systems.has('kafka') ? [KEY_COLUMN] : []),
    ...added.map(propertyColumn),
    {
      id: 'source',
      header: COLUMN_LABELS.source,
      accessor: searchSourceWord,
      cell: (r) => createElement(SearchSourceBadge, { row: r }),
      kind: 'status',
      badge: true,
      priority: 'low',
    },
  ];
}
