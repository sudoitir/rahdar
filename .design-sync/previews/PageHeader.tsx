import { PageHeader, Button, StatusBadge } from 'rahdar-web';

export const TitleAndDescription = () => (
  <PageHeader title="Subscriptions" description="Durable subscriptions on the production cluster and who is consuming them." />
);

export const WithMetaAndActions = () => (
  <PageHeader
    title="Address settings"
    description="Policies applied to matching addresses."
    meta={<StatusBadge tone="neutral">production</StatusBadge>}
    actions={<Button>New setting</Button>}
  />
);
