import { Anchor, Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { RemedyBlock } from '../../ui/RemedyBlock.tsx';
import { useCan } from '../auth/useCan.ts';
import { FEATURE } from '../clusterFeatureIds.ts';
import { supportedFeaturesLink, type FeatureEntry } from './useClusterFeature.ts';

/**
 * The page at the address of a view the cluster cannot do (ADR-0258): it names the view, says it is not available on
 * this cluster, gives the reason and how to turn it on, and leads to the feature's row in Supported features. A feature
 * that cannot exist on the cluster's system says so in those words and has no remedy. It is not an error: the cluster is
 * working, and this is not something it does.
 */
export function FeatureUnavailable({
  clusterId,
  entry,
  redacted = false,
}: Readonly<{ clusterId: string; entry: FeatureEntry; redacted?: boolean }>) {
  const notApplicable = entry.state === 'NOT_APPLICABLE';
  const { can } = useCan();
  // Kafka Connect is reached through an endpoint registered in the cluster's connection settings: whoever may change them is led there.
  const connectEndpoint =
    (entry.id === FEATURE.kafkaConnectors || entry.id === FEATURE.kafkaConnectorsManage) &&
    can('cluster:write', clusterId);
  return (
    <Page>
      <PageHeader title={entry.label} />
      <EmptyState
        kind="empty"
        title={notApplicable ? 'Not on this kind of cluster' : 'Not available on this cluster'}
        description={
          <>
            <p>{entry.reason}</p>
            {notApplicable ? null : connectEndpoint && !entry.remedy ? (
              <p>The endpoint of a Connect worker is registered in this cluster's connection settings.</p>
            ) : (
              <RemedyBlock remedy={entry.remedy} redacted={redacted} />
            )}
          </>
        }
        action={
          notApplicable ? (
            <Anchor component={Link} to={`/clusters/${clusterId}`} size="sm">
              Go to this cluster
            </Anchor>
          ) : (
            <>
              {connectEndpoint ? (
                <Button component={Link} to={`/clusters/${clusterId}/settings?tab=clusters-connection`} size="xs">
                  Register or change the Connect endpoint
                </Button>
              ) : null}
              <Button
                component={Link}
                to={supportedFeaturesLink(clusterId, entry.id)}
                size="xs"
                variant={connectEndpoint ? 'default' : 'filled'}
              >
                Open Supported features
              </Button>
              <Anchor component={Link} to={`/clusters/${clusterId}`} size="sm">
                Go to this cluster
              </Anchor>
            </>
          )
        }
      />
    </Page>
  );
}
