import { Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { subscriptionNameOf } from '../../kernel/api/resourceId.ts';
import { useManifestFeature } from '../../kernel/manifest.ts';
import { useCluster } from '../clusters/index.ts';

/** The kind and the name an id carries. An id of several parts does not say which is the name, so it is left to type. */
function partsOf(id: string) {
  const [kind, ...path] = id.split('/');
  return { kind, name: path.length === 1 ? subscriptionNameOf(id) : undefined };
}

/** Where a subscription cannot be seen: the way to ask its owners. It says nothing about whether it exists. */
export function AskForAccess({ clusterId, id }: Readonly<{ clusterId: string; id: string }>) {
  const enabled = useManifestFeature('requests')?.enabled === true;
  const parts = partsOf(id);
  const kind = (useCluster(clusterId).data?.kinds ?? []).find((k) => k.id === parts.kind);
  if (!enabled || !kind) return null;
  return (
    <Button
      size="xs"
      component={Link}
      to="/requests"
      search={{ ask: clusterId, kind: kind.id, access: true, name: parts.name } as never}
    >
      Ask for access
    </Button>
  );
}
