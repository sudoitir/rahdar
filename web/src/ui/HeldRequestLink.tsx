import { Anchor } from '@mantine/core';

import { operationPath } from './held.ts';
import { followInApp } from './inAppNavigation.ts';

/** The link from an outcome to its operation's page, which opens in a new tab on a modified click. */
export function HeldRequestLink({ id, label = 'View request' }: Readonly<{ id: string; label?: string }>) {
  const to = operationPath(id);
  return (
    <Anchor href={to} size="sm" underline="always" onClick={(event) => followInApp(event, to)}>
      {label}
    </Anchor>
  );
}
