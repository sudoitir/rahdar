import { absoluteLabel, clockLabel } from '../../kernel/time/time.ts';
import { AUTO, localZone } from '../../kernel/time/timezone.ts';
import type { Column } from '../../ui/table/index.ts';
import type { BrokerEventView } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

/** UTC or the display zone, second precision: a broker event's useful comparison is to another one. */
export function occurredAt(e: BrokerEventView): string {
  return absoluteLabel(e.occurredAt);
}

export function subjectOf(e: BrokerEventView): string {
  return e.consumerName ?? e.sessionName ?? e.connectionName ?? e.routingName ?? '—';
}

/** The figures of a delivery summary; null for another event and for a summary that lacks them. */
function deliveryOf(e: BrokerEventView): { messages: string; from: string; to: string } | null {
  if (e.type !== 'openbroker.message.delivered') return null;
  const { count, from, to } = e.props ?? {};
  if (typeof count !== 'number' || typeof from !== 'string' || typeof to !== 'string') return null;
  return { messages: `${formatNumber(count)} ${count === 1 ? 'message' : 'messages'}`, from, to };
}

/**
 * What a delivery summary says, in words: a `openbroker.message.delivered` event is the deliveries on one
 * destination and subscription over one flush interval, not one delivery. `null` for every other event, and for a
 * summary whose properties lack the figures.
 */
export function summaryOf(e: BrokerEventView): string | null {
  const delivered = deliveryOf(e);
  if (!delivered) return null;
  const { messages, from, to } = delivered;
  const where = e.routingName
    ? `${e.destination ?? 'a destination'}/${e.routingName}`
    : (e.destination ?? 'a destination');
  return `${messages} delivered on ${where} between ${absoluteLabel(from)} and ${absoluteLabel(to)}`;
}

/**
 * The same in a row of the grid, whose other columns already say the day, the destination and the subject: only a
 * subscription that is not the subject is named again.
 */
export function shortSummaryOf(e: BrokerEventView): string {
  const delivered = deliveryOf(e);
  if (!delivered) return '';
  const day = Date.parse(e.occurredAt);
  const to = e.routingName && e.routingName !== subjectOf(e) ? ` to ${e.routingName}` : '';
  return `${delivered.messages}${to}, ${clockLabel(delivered.from, day)} to ${clockLabel(delivered.to, day)}`;
}

/** What an event is about, from the middle of its `openbroker.<family>.<verb>` type, so the grid can be read by family. */
const FAMILIES: Record<string, string> = {
  consumer: 'consumer',
  channel: 'channel',
  client: 'connection',
  resource: 'resource',
  message: 'message',
  route: 'route',
};

export function family(type: string): string {
  return FAMILIES[type.split('.')[1] ?? ''] ?? 'other';
}

const CARRY_ALL = { remote: true, summary: true };

/**
 * The events grid's columns. The time identifies a row and is never hidden; the type and what the
 * event is about go next, and the family word and the remote address are the first to be hidden when
 * the table is narrow. The time is written in the display zone `zone`, which the header states, so a
 * view builds its columns again when the zone changes. The spare width goes to what happened, the one value that is a
 * sentence, and to the names while no event has one. `remote` and `summary` say what the events carry: a column with no
 * value would take the room of one that has.
 */
export function eventColumns(
  zone: string,
  { remote, summary }: Readonly<{ remote: boolean; summary: boolean }> = CARRY_ALL,
): Column<BrokerEventView>[] {
  return [
    {
      id: 'time',
      header: 'Time',
      accessor: occurredAt,
      description: `When the broker raised the notification, in ${zone === AUTO ? localZone() : zone}`,
      kind: 'time',
      priority: 'essential',
    },
    // Wide enough for the longest standard type: they share a prefix, so a cut one names nothing.
    {
      id: 'type',
      groupable: true,
      header: 'Type',
      accessor: (e) => e.type,
      kind: 'code',
      priority: 'high',
      min: 30,
      grow: false,
    },
    {
      id: 'family',
      groupable: true,
      header: 'Family',
      accessor: (e) => family(e.type),
      kind: 'status',
      priority: 'low',
    },
    {
      id: 'destination',
      groupable: true,
      header: 'Destination',
      accessor: (e) => e.destination ?? '—',
      kind: 'identifier',
      priority: 'high',
      min: 14,
      grow: !summary,
    },
    {
      id: 'subject',
      header: 'Subject',
      accessor: subjectOf,
      kind: 'identifier',
      priority: 'high',
      min: 14,
      grow: !summary,
    },
    ...(summary
      ? [
          {
            id: 'summary',
            header: 'What happened',
            accessor: shortSummaryOf,
            kind: 'text',
            // A delivery's count and its two clock times, whole beside the other columns in a 1280 px window.
            min: 32,
            max: 80,
            priority: 'high',
          } as const,
        ]
      : []),
    ...(remote
      ? [
          {
            id: 'remote',
            header: 'Remote',
            accessor: (e: BrokerEventView) => e.remoteAddress ?? '—',
            kind: 'code',
            priority: 'low',
            // An address without its port does not say which client it was.
            min: 18,
            grow: false,
          } as const,
        ]
      : []),
  ];
}
