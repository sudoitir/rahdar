import { DataTable, StatusBadge, EmptyState } from 'rahdar-web';

const rows = [
  { id: 'q1', name: 'orders.created', messages: 1204, consumers: 8, state: 'Live', updated: '2026-12-06 09:41' },
  { id: 'q2', name: 'orders.paid', messages: 12, consumers: 4, state: 'Live', updated: '2026-12-06 09:41' },
  { id: 'q3', name: 'billing.retry', messages: 48210, consumers: 0, state: 'Stalled', updated: '2026-12-06 08:12' },
];

const columns = [
  { id: 'name', header: 'Queue', kind: 'identifier', priority: 'essential', accessor: (r) => r.name },
  { id: 'messages', header: 'Messages', kind: 'number', priority: 'essential', accessor: (r) => r.messages, cell: (r) => r.messages.toLocaleString('en') },
  { id: 'consumers', header: 'Consumers', kind: 'number', priority: 'high', accessor: (r) => r.consumers },
  { id: 'state', header: 'State', kind: 'status', priority: 'high', badge: true, accessor: (r) => r.state, cell: (r) => <StatusBadge tone={r.state === 'Live' ? 'neutral' : 'warning'}>{r.state}</StatusBadge> },
  { id: 'updated', header: 'Updated', kind: 'time', priority: 'low', accessor: (r) => r.updated },
];

export const Static = () => (
  <DataTable variant="static" label="Queues" columns={columns} data={rows} rowKey={(r) => r.id} empty={<EmptyState kind="empty" title="No queues" />} />
);

export const Empty = () => (
  <DataTable variant="static" label="Queues" columns={columns} data={[]} rowKey={(r) => r.id} empty={<EmptyState kind="empty" title="No queues" description="Queues appear once a producer sends to an address." />} />
);
