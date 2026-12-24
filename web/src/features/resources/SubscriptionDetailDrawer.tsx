import { useMemo } from 'react';
import { Button, Drawer, Group, Stack } from '@mantine/core';
import { Link, useParams } from '@tanstack/react-router';

import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { subscriptionRef } from '../../kernel/api/resourceId.ts';
import { destinationOf, routingTypeOf, type SubscriptionView } from './api.ts';
import { OwnerChip } from '../../kernel/auth/OwnerChip.tsx';
import { useClusterFeature } from '../../kernel/shell/useClusterFeature.ts';
import { useSlot } from '../../kernel/slots.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useCluster } from '../clusters/index.ts';
import { AskForAccess } from './AskForAccess.tsx';
import { searchLocation } from '../sql/index.ts';
import { subscriptionNodeColumns } from './subscriptionColumns.ts';
import { SubscriptionLifecycleActions } from './SubscriptionLifecycleActions.tsx';

type NodeCell = SubscriptionView['perNode'][number];

const nodeKey = (cell: NodeCell) => cell.nodeId;

/**
 * Per-node breakdown for one subscription row, its lifecycle actions, a jump into the message browser,
 * and whatever the enabled features add below (`subscription.detail.panels`), such as its recent history.
 */
export function SubscriptionDetailDrawer({
  subscription,
  missing,
  onClose,
}: Readonly<{
  subscription: SubscriptionView | null;
  /** The name of the open subscription when it can no longer be found, to say so in place of its detail. */
  missing?: string;
  onClose: () => void;
}>) {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  const panels = useSlot('subscription.detail.panels');
  const nodeColumns = useMemo(subscriptionNodeColumns, []);
  const cluster = useCluster(clusterId);
  // Message search is offered only where the cluster can read messages; the page itself checks the permission.
  const searchable = useClusterFeature(clusterId, FEATURE.messagesBrowse).visible;

  return (
    <Drawer
      opened={subscription !== null || Boolean(missing)}
      onClose={onClose}
      position="right"
      size="lg"
      title={
        subscription
          ? [...new Set([destinationOf(subscription), subscription.name].filter(Boolean))].join(' / ')
          : (missing ?? '')
      }
    >
      {!subscription && missing ? (
        // Access lost while the subscription was open looks the same as a subscription that is gone: the listing no longer has it.
        <EmptyState
          kind="empty"
          title="Subscription not found"
          description={`No subscription named ${missing} is on this cluster that you can see. It may have been deleted, or your access to it may have been removed.`}
          action={
            <Group gap="sm" justify="center">
              <AskForAccess clusterId={clusterId} name={missing} />
              <Button size="xs" variant="default" onClick={onClose}>
                Close
              </Button>
            </Group>
          }
        />
      ) : null}
      {subscription ? (
        <Stack gap="md">
          <Group gap="sm">
            <StatusBadge>{routingTypeOf(subscription).toLowerCase()}</StatusBadge>
            <StatusBadge>{subscription.durable ? 'durable' : 'non-durable'}</StatusBadge>
            {subscription.clusterWide ? null : (
              <StatusBadge>{`${subscription.nodesPresent}/${subscription.nodesTotal} nodes`}</StatusBadge>
            )}
            <OwnerChip team={subscription.ownerTeam} />
          </Group>
          {/* Every action on one line: where to read its messages first, then what changes it. */}
          <Group gap="sm" align="flex-start">
            <Button
              size="xs"
              variant="default"
              component={Link}
              to={`/clusters/${clusterId}/subscriptions/${encodeURIComponent(subscriptionRef(subscription))}/messages`}
              onClick={onClose}
            >
              Browse messages
            </Button>
            {searchable && cluster.data ? (
              <Button
                size="xs"
                variant="default"
                component={Link}
                {...searchLocation(cluster.data.name, subscription.name)}
                onClick={onClose}
              >
                Search messages
              </Button>
            ) : null}
            <SubscriptionLifecycleActions clusterId={clusterId} subscription={subscription} onClose={onClose} />
          </Group>

          {subscription.clusterWide ? null : (
            <Section title="Per node" headingLevel={3}>
              <DataTable
                variant="static"
                label={`${subscription.name} per node`}
                columns={nodeColumns}
                data={subscription.perNode}
                rowKey={nodeKey}
                height={{ maxRows: 8 }}
                empty={
                  <EmptyState
                    kind="empty"
                    title="No node reported this subscription"
                    description="The last scrape returned no per-node figures for it."
                  />
                }
              />
            </Section>
          )}

          {panels.map(({ id, Component }) => (
            <Component
              key={id}
              clusterId={clusterId}
              subscription={{ id: subscription.id, kind: subscription.kind, name: subscription.name }}
              onClose={onClose}
            />
          ))}
        </Stack>
      ) : null}
    </Drawer>
  );
}
