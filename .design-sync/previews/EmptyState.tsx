import { EmptyState, Button } from 'rahdar-web';

export const Empty = () => (
  <EmptyState
    kind="empty"
    title="No subscriptions"
    description="A subscription appears here once a consumer attaches to an address with a durable name."
    action={<Button>Create subscription</Button>}
  />
);

export const Filtered = () => (
  <EmptyState kind="filtered" title="No subscriptions match" description="Nothing matches “billing”." onClearFilters={() => {}} />
);

export const Unreachable = () => (
  <EmptyState kind="unreachable" title="Subscriptions may be incomplete" nodes={['broker-2', 'broker-5']} />
);
