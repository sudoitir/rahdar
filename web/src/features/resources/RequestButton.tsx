import { Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { useManifestFeature } from '../../kernel/manifest.ts';
import { useCluster } from '../clusters/index.ts';

/** For who may create nothing of this type on the cluster: the way to ask those who may. */
export function RequestButton({
  clusterId,
  type,
  noun,
}: Readonly<{ clusterId: string; type: 'destination' | 'subscription'; noun: string }>) {
  const { can, createPatterns, loading } = useCan();
  const enabled = useManifestFeature('requests')?.enabled === true;
  const kind = (useCluster(clusterId).data?.kinds ?? []).find(
    (k) => k.resourceClass === type.toUpperCase() && k.verbs.includes('create'),
  );
  // Nothing while it is not known: the button would come and go.
  const refused = !loading && !can(`${type}:create`, clusterId) && createPatterns(clusterId, type)?.length === 0;
  if (!enabled || !kind || !refused) return null;
  return (
    <Button
      size="xs"
      variant="default"
      component={Link}
      to="/requests"
      search={{ ask: clusterId, kind: kind.id } as never}
    >
      Request a {noun}
    </Button>
  );
}
