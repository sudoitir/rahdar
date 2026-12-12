import type { ReactNode } from 'react';
import { Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';

/** An estate with no cluster yet: what a cluster is, and the way to add one (the Dashboard, Subscriptions and Clusters). */
export function NoClusters({ action }: Readonly<{ action: ReactNode }>) {
  return (
    <EmptyState
      kind="empty"
      title="No clusters yet"
      description="A cluster is a set of brokers of one system, such as Apache Kafka or ActiveMQ Artemis, that Rahdar watches and manages together. Register the first one: choose its system, give the addresses Rahdar should connect to, and check the connection before saving. It appears here and in the cluster switcher once it is saved."
      action={action}
    />
  );
}

/**
 * Register cluster, the estate's way to add one: kept visible and disabled, with the reason, for an operator
 * without `cluster:write` on Rahdar; offered while grants are still loading.
 */
export function RegisterCluster({ variant = 'filled' }: Readonly<{ variant?: 'filled' | 'default' }>) {
  const { can, loading } = useCan();
  const denied = !loading && !can('cluster:write');
  return (
    <PermissionGate
      what="registering a cluster"
      verdict={
        denied
          ? { kind: 'blocked', reason: 'Registering a cluster needs the cluster:write permission on Rahdar.' }
          : { kind: 'allowed', uncertain: false }
      }
    >
      {denied ? (
        <Button variant={variant} disabled>
          Register cluster
        </Button>
      ) : (
        <Button component={Link} to="/clusters/new" variant={variant}>
          Register cluster
        </Button>
      )}
    </PermissionGate>
  );
}
