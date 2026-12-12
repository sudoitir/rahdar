import { Anchor, Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { EmptyState } from '../../ui/EmptyState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { RemedyBlock } from '../../ui/RemedyBlock.tsx';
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
  return (
    <Page>
      <PageHeader title={entry.label} />
      <EmptyState
        kind="empty"
        title={notApplicable ? 'Not on this kind of cluster' : 'Not available on this cluster'}
        description={
          <>
            <p>{entry.reason}</p>
            {notApplicable ? null : <RemedyBlock remedy={entry.remedy} redacted={redacted} />}
          </>
        }
        action={
          notApplicable ? (
            <Anchor component={Link} to={`/clusters/${clusterId}`} size="sm">
              Go to this cluster
            </Anchor>
          ) : (
            <>
              <Button component={Link} to={supportedFeaturesLink(clusterId, entry.id)} size="xs">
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
