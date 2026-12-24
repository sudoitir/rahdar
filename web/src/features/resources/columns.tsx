import { nameOf, refOf, virtualHostOf } from '../../kernel/api/resourceId.ts';
import type { ReactNode } from 'react';

import { OwnerChip } from '../../kernel/auth/OwnerChip.tsx';
import { ResourceLink } from '../../kernel/actions/ResourceLink.tsx';
import { kindColumn, MiddleTruncate, type Column } from '../../ui/table/index.ts';
import type { DestinationView, ConnectionView, ConsumerView, ProducerView, ChannelView } from './api.ts';
import { CloseConnectionAction } from './CloseConnection.tsx';

/** What a row action needs that the row itself does not carry. */
export interface ColumnDeps {
  clusterId: string;
  /** When the rows on screen were fetched, in epoch ms. A close depends on it. */
  fetchedAt: number | null;
  /** Closing is refused to the viewer here, so each row's control has its "Why?" beside it. */
  closeBlocked?: boolean;
  /** The id of the cluster's system, for the columns only one system has. */
  system?: string;
  /** Every destination of the cluster is of one kind, which the page's title and description name: no Kind column. */
  oneKind?: boolean;
}

/**
 * A value that names another resource, as a link to it (ADR-0107) — or as plain text when the
 * feature presenting it is disabled, or when the broker gave no value. Its text is shortened in the
 * middle like any identifier, so names that differ only at the end stay apart.
 */
function linked(
  role: 'subscription' | 'destination' | 'connection' | 'channel',
  id: string | null | undefined,
): ReactNode {
  if (!id) return '';
  const ref = refOf(id);
  const target = (role === 'connection' || role === 'channel' ? { ...ref, nodeId: '', nodeName: '' } : ref) as never;
  return (
    <ResourceLink kind={role} target={target}>
      <MiddleTruncate text={ref.name} />
    </ResourceLink>
  );
}

/**
 * The trailing action column: the verb a row's finding implies, beside the row rather than behind a
 * selection or a detail pane. The action names itself; the header does not. `label` is the text of
 * the control, which is what the column is sized by.
 */
function actionColumn<T>(label: string, blocked: boolean | undefined, render: (row: T) => ReactNode): Column<T> {
  return {
    id: 'action',
    header: 'Action',
    accessor: () => label,
    cell: render,
    kind: 'status',
    priority: 'high',
    // The control has padding of its own beyond its label, and room for the "Why?" beside it where it is blocked.
    min: label.length + (blocked ? 13 : 4),
  };
}

/** The node a row came from: never hidden, so a row is always attributable. */
function nodeColumn<T extends { nodeName: string }>(): Column<T> {
  return {
    id: 'node',
    groupable: true,
    header: 'Node',
    accessor: (r) => r.nodeName,
    kind: 'identifier',
    priority: 'essential',
  };
}

/** How a destination delivers, as an operator reads it. */
const DELIVERY: Record<DestinationView['delivery'][number], string> = {
  POINT_TO_POINT: 'Point to point',
  PUBLISH_SUBSCRIBE: 'Publish-subscribe',
};

/** Each resource's columns. The first column identifies a row; the node column is never hidden. */
export const resourceColumns = {
  destinations: ({ system, oneKind }: ColumnDeps): Column<DestinationView>[] => [
    {
      id: 'name',
      header: system === 'kafka' ? 'Topic' : 'Destination',
      accessor: (r) => r.name,
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'name',
    },
    // The same exchange name exists in each virtual host, so the host is part of what a row is.
    ...(system === 'rabbitmq'
      ? [
          {
            id: 'vhost',
            groupable: true,
            header: 'Virtual host',
            accessor: (r: DestinationView) => virtualHostOf(r.id),
            kind: 'identifier' as const,
            priority: 'essential' as const,
            min: 12,
            max: 24,
            grow: false,
          },
        ]
      : []),
    ...(oneKind ? [] : [kindColumn<DestinationView>()]),
    {
      id: 'owner',
      groupable: true,
      header: 'Owner',
      description: 'The team whose patterns own this destination',
      accessor: (r) => r.ownerTeam?.name ?? '',
      cell: (r) => <OwnerChip team={r.ownerTeam} />,
      kind: 'status',
      badge: true,
      // A team name fits in nine characters; any wider and the row would push a column out at 1280 px.
      max: 9,
      priority: 'high',
    },
    {
      id: 'delivery',
      groupable: true,
      header: 'Delivery',
      description: 'To one consumer, to every subscription, or both',
      accessor: (r) => r.delivery.map((mode) => DELIVERY[mode]).join(', ') || '—',
      kind: 'status',
      priority: 'low',
    },
    {
      id: 'subscriptions',
      header: 'Subscriptions',
      accessor: (r) => r.subscriptionCount,
      kind: 'number',
      priority: 'high',
    },
    { id: 'depth', header: 'Messages', accessor: (r) => r.messageCount, kind: 'number', priority: 'high' },
    // Closing a destination's consumers is in the row's menu, not a button on every row: the destination carries no
    // consumer count, so a button would sit on rows that have none to close.
    nodeColumn<DestinationView>(),
  ],
  consumers: ({ clusterId, fetchedAt, closeBlocked }: ColumnDeps): Column<ConsumerView>[] => [
    {
      id: 'subscription',
      groupable: true,
      header: 'Subscription',
      accessor: (r) => nameOf(r.subscription),
      cell: (r) => linked('subscription', r.subscription),
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'subscription',
    },
    {
      id: 'destination',
      groupable: true,
      header: 'Destination',
      accessor: (r) => nameOf(r.destination),
      cell: (r) => linked('destination', r.destination),
      kind: 'identifier',
      priority: 'high',
    },
    kindColumn<ConsumerView>(),
    {
      id: 'protocol',
      groupable: true,
      header: 'Protocol',
      accessor: (r) => r.protocol ?? '',
      kind: 'status',
      priority: 'low',
    },
    { id: 'delivered', header: 'Delivered', accessor: (r) => r.messagesDelivered, kind: 'number', priority: 'high' },
    { id: 'acked', header: 'Acked', accessor: (r) => r.messagesAcknowledged, kind: 'number', priority: 'low' },
    {
      id: 'inFlight',
      header: 'In flight',
      description: 'Delivered to this consumer and not yet acknowledged',
      accessor: (r) => r.messagesInFlight,
      kind: 'number',
      priority: 'high',
    },
    nodeColumn<ConsumerView>(),
    actionColumn<ConsumerView>('Close', closeBlocked, (row) => (
      <CloseConnectionAction
        clusterId={clusterId}
        kind="consumer"
        nodeId={row.nodeId}
        nodeName={row.nodeName}
        targetId={row.id}
        rowLabel={nameOf(row.subscription) || nameOf(row.id)}
        fetchedAt={fetchedAt}
      />
    )),
  ],
  channels: ({ clusterId, fetchedAt, closeBlocked }: ColumnDeps): Column<ChannelView>[] => [
    {
      id: 'channel',
      header: 'Channel',
      accessor: (r) => nameOf(r.id),
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'channel',
    },
    kindColumn<ChannelView>(),
    { id: 'user', groupable: true, header: 'User', accessor: (r) => r.user ?? '', kind: 'text', priority: 'high' },
    {
      id: 'conn',
      header: 'Connection',
      accessor: (r) => nameOf(r.connection),
      cell: (r) => linked('connection', r.connection),
      kind: 'identifier',
      priority: 'low',
    },
    { id: 'consumers', header: 'Consumers', accessor: (r) => r.consumerCount, kind: 'number', priority: 'high' },
    { id: 'producers', header: 'Producers', accessor: (r) => r.producerCount, kind: 'number', priority: 'high' },
    nodeColumn<ChannelView>(),
    actionColumn<ChannelView>('Close', closeBlocked, (row) => (
      <CloseConnectionAction
        clusterId={clusterId}
        kind="channel"
        nodeId={row.nodeId}
        nodeName={row.nodeName}
        targetId={row.id}
        rowLabel={row.user ?? nameOf(row.id)}
        fetchedAt={fetchedAt}
      />
    )),
  ],
  connections: ({ clusterId, fetchedAt, closeBlocked }: ColumnDeps): Column<ConnectionView>[] => [
    {
      id: 'remote',
      header: 'Remote address',
      accessor: (r) => r.remoteAddress ?? '',
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'remote',
    },
    kindColumn<ConnectionView>(),
    {
      id: 'protocol',
      groupable: true,
      header: 'Protocol',
      accessor: (r) => r.protocol ?? '',
      kind: 'status',
      priority: 'low',
    },
    { id: 'client', header: 'Client id', accessor: (r) => r.clientId ?? '', kind: 'identifier', priority: 'high' },
    { id: 'channels', header: 'Channels', accessor: (r) => r.channelCount, kind: 'number', priority: 'high' },
    nodeColumn<ConnectionView>(),
    actionColumn<ConnectionView>('Close', closeBlocked, (row) => (
      <CloseConnectionAction
        clusterId={clusterId}
        kind="connection"
        nodeId={row.nodeId}
        nodeName={row.nodeName}
        targetId={row.id}
        rowLabel={row.clientId || row.remoteAddress || nameOf(row.id)}
        fetchedAt={fetchedAt}
      />
    )),
  ],
  producers: (): Column<ProducerView>[] => [
    {
      id: 'destination',
      groupable: true,
      header: 'Destination',
      accessor: (r) => nameOf(r.destination),
      cell: (r) => linked('destination', r.destination),
      kind: 'identifier',
      priority: 'essential',
      sortKey: 'destination',
    },
    kindColumn<ProducerView>(),
    { id: 'client', header: 'Client', accessor: (r) => r.clientId ?? '', kind: 'text', priority: 'high' },
    {
      id: 'protocol',
      groupable: true,
      header: 'Protocol',
      accessor: (r) => r.protocol ?? '',
      kind: 'status',
      priority: 'low',
    },
    { id: 'sent', header: 'Sent', accessor: (r) => r.messagesSent, kind: 'number', priority: 'high' },
    nodeColumn<ProducerView>(),
  ],
};
