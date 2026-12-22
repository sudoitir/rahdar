import { Text } from '@mantine/core';

import { IndexSubscriptions } from './IndexSubscriptions.tsx';

/** Settings section: which subscriptions Message search keeps a searchable copy of. */
export function IndexSection() {
  return (
    <>
      <Text size="sm" c="dimmed">
        Keeps a searchable copy of messages, bodies included, after they are consumed.
      </Text>
      <IndexSubscriptions />
    </>
  );
}
