import { Anchor } from '@mantine/core';
import { useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';

import { clusterKey, request } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';

/** A cluster's name, linked to it; its id when the name cannot be read. With `name` nothing is asked for. */
export function ClusterName({ id, name }: Readonly<{ id: string; name?: string | null }>) {
  const cluster = useQuery({
    queryKey: clusterKey(id),
    queryFn: () => request<components['schemas']['ClusterDetail']>(`/clusters/${id}`),
    retry: false,
    enabled: !name,
  });
  return (
    <Anchor component={Link} to={`/clusters/${id}`} size="sm">
      {name ?? cluster.data?.name ?? id}
    </Anchor>
  );
}
