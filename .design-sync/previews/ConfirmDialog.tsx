import { ConfirmDialog, DescriptionList } from 'rahdar-web';

export const Default = () => (
  <ConfirmDialog
    opened
    onClose={() => {}}
    onConfirm={() => {}}
    title="Pause consumers"
    confirmLabel="Pause 2 queues"
    consequence="Consumers on orders.created and orders.paid stop receiving messages until resumed."
  />
);

export const DangerHold = () => (
  <ConfirmDialog
    opened
    tone="danger"
    onClose={() => {}}
    onConfirm={() => {}}
    title="Delete subscription"
    confirmLabel="Delete subscription ORDERS"
    consequence={<DescriptionList items={[{ term: 'Nodes', value: 'broker-1, broker-2' }, { term: 'Messages destroyed', value: '1,204' }]} />}
  />
);
