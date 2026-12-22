import { Anchor } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { Notice } from '../../ui/Notice.tsx';
import type { FeatureStatus } from './useClusterFeature.ts';

/**
 * Over a page whose reads the broker refuses the connection's account: the page stays, so it works as soon as the right
 * is granted, and says why it may be empty and where to read the grant.
 */
export function FeatureRefusedNotice({ status }: Readonly<{ status: FeatureStatus }>) {
  if (!status.refusal) return null;
  const { reason, link } = status.refusal;
  return (
    <Notice
      tone="warning"
      title="The broker refuses this to the connection's account"
      action={
        link ? (
          <Anchor component={Link} to={link.to} size="sm">
            {link.label}
          </Anchor>
        ) : undefined
      }
    >
      {reason}
    </Notice>
  );
}
