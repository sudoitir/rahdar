import { Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useManifestFeature } from '../../kernel/manifest.ts';
import { useCluster } from '../clusters/index.ts';

/** Where a name cannot be seen: the way to ask its owners. It says nothing about whether the name exists. */
export function AskForAccess({ clusterId, name }: Readonly<{ clusterId: string; name: string }>) {
  const enabled = useManifestFeature('requests')?.enabled === true;
  const kind = (useCluster(clusterId).data?.kinds ?? []).find((k) => k.resourceClass === 'SUBSCRIPTION');
  if (!enabled || !kind) return null;
  return (
    <Button
      size="xs"
      component={Link}
      to="/requests"
      search={{ ask: clusterId, kind: kind.id, access: true, name } as never}
    >
      Ask for access
    </Button>
  );
}
