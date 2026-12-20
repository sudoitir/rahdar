import { Button, Text } from '@mantine/core';
import { useParams } from '@tanstack/react-router';

import { useClusterKinds } from '../../kernel/shell/useClusterSystem.ts';
import { clockLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { followInApp } from '../../ui/inAppNavigation.ts';
import { Notice } from '../../ui/Notice.tsx';
import { overviewHref, type OverviewLink } from '../../ui/overview/links.ts';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { ActivityList } from '../../ui/overview/ActivityList.tsx';
import { AttentionList } from '../../ui/overview/AttentionList.tsx';
import { FigureBand } from '../../ui/overview/FigureBand.tsx';
import { HealthSummary } from '../../ui/overview/HealthSummary.tsx';
import { OverviewAnchor } from '../../ui/overview/OverviewLink.tsx';
import { OverviewSkeleton } from '../../ui/overview/OverviewSkeleton.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useClusterOverview, type ClusterOverviewView, type OverviewNode } from './api.ts';
import classes from './ClusterOverview.module.css';
import { nodeColumns } from './nodeColumns.tsx';
import {
  activityLinks,
  activityRows,
  attentionRows,
  clusterLink,
  healthProps,
  sharedFigures,
  sourceNotes,
  systemFigures,
} from './words.ts';

const nodeKey = (node: OverviewNode) => node.id;

const answeredState = (node: OverviewNode): OverviewNode =>
  node.answered ? node : { ...node, state: 'Did not answer', tone: 'DANGER' };

/** A next step of the error state: a button that is a link, so a modified click opens a new tab. */
function ActionLink({ link }: Readonly<{ link: OverviewLink }>) {
  const href = overviewHref(link);
  return (
    <Button component="a" href={href} variant="default" size="xs" onClick={(event) => followInApp(event, href)}>
      {link.label}
    </Button>
  );
}

/**
 * The nodes the section lists beside Recent activity, worst first as the server sorts them; the rest are counted and
 * left to Topology, so a large cluster does not make the page a node list.
 */
const NODES_SHOWN = 10;

/** The nodes: a table, or the sentence that says why there is none. A missing list is never an empty one. */
function Nodes({ overview }: Readonly<{ overview: ClusterOverviewView }>) {
  const { clusterId, health, nodes } = overview;
  let body;
  if (health.verdict === 'NOT_CONTACTED') {
    body = (
      <EmptyState
        kind="empty"
        title="No nodes yet"
        description="The nodes are listed here once Rahdar reaches the cluster."
      />
    );
  } else if (nodes.items.length === 0 && nodes.state !== 'OK') {
    body = (
      <EmptyState
        kind="empty"
        title="Nodes not shown"
        description={`${nodes.reason ?? 'The nodes could not be read.'}${
          nodes.state === 'WITHHELD' ? '' : ' They are read again with the next refresh.'
        }`}
      />
    );
  } else {
    // A node that did not answer is listed with that state, not with the last one it reported.
    const shown = nodes.items.slice(0, NODES_SHOWN).map(answeredState);
    const more = nodes.truncated + nodes.items.length - shown.length;
    body = (
      <>
        <DataTable
          variant="static"
          columnsMenu={false}
          label="Nodes"
          columns={nodeColumns(clusterId)}
          data={shown}
          rowKey={nodeKey}
          height={{ maxRows: Math.max(1, shown.length) }}
          empty={<EmptyState kind="empty" title="No nodes" description="This cluster has not reported a node yet." />}
        />
        {more > 0 ? (
          <Text size="sm" c="dimmed" className={classes.more}>
            and {more} more in{' '}
            <OverviewAnchor link={clusterLink(clusterId, 'Topology', 'topology')}>Topology</OverviewAnchor>
          </Text>
        ) : null}
        {nodes.reason || health.verdict === 'UNREACHABLE' ? (
          <Text size="sm" c="dimmed" className={classes.more}>
            {nodes.reason ?? 'No node answered, so their state is not current.'}
          </Text>
        ) : null}
      </>
    );
  }
  return (
    <Section title="Nodes" description={`${health.nodes.answered} of ${health.nodes.total} answered`}>
      {body}
    </Section>
  );
}

function Loaded({ overview }: Readonly<{ overview: ClusterOverviewView }>) {
  const { clusterId, attention, activity, system } = overview;
  const own = systemFigures(overview);
  const shared = sharedFigures(overview);
  const rows = attentionRows(clusterId, attention.items);
  return (
    <div className={classes.root}>
      <HealthSummary
        {...healthProps(clusterId, overview.health, {
          rows,
          more: attention.truncated,
          complete: attention.state === 'OK',
        })}
      />
      <AttentionList
        rows={rows}
        more={attention.truncated}
        complete={attention.state === 'OK'}
        notes={sourceNotes(attention.sources)}
      />
      <Section title="Key figures">
        <FigureBand label="Key figures" figures={shared} />
      </Section>
      {own.length > 0 ? (
        <Section title={`${system.name} figures`}>
          <FigureBand label={`${system.name} figures`} figures={own} alignWith={shared} />
        </Section>
      ) : null}
      <div className={classes.columns}>
        <ActivityList
          rows={activityRows(clusterId, activity.items)}
          complete={activity.state === 'OK'}
          notes={sourceNotes(activity.sources)}
          links={activityLinks(clusterId, activity.sources)}
        />
        <Nodes overview={overview} />
      </div>
    </div>
  );
}

/**
 * A cluster's own address: is it all right, what needs the operator first, how much is moving, what just happened,
 * which node. It refreshes in place every 15 s and on focus; a refresh that fails keeps what was read and says so.
 */
export function ClusterOverview() {
  const { clusterId } = useParams({ strict: false }) as { clusterId: string };
  // Times in the page are shown in the display zone, and repainted when it changes.
  useDisplayZone();
  const query = useClusterOverview(clusterId);
  const systemName = useClusterKinds(clusterId)?.system?.name;
  const { data, error, isPending, isError, errorUpdatedAt, refetch, isFetching } = query;

  if (isPending) {
    return (
      <Page>
        {/* The subtitle's line is held, so the page does not move when it arrives. */}
        <PageHeader title="Overview" meta={'\u00a0'} />
        <OverviewSkeleton systemName={systemName} />
      </Page>
    );
  }
  if (isError && !data) {
    return (
      <Page>
        <PageHeader title="Overview" meta={'\u00a0'} />
        <ErrorState
          error={error}
          onRetry={() => void refetch()}
          retryVariant="filled"
          next="The cluster's overview could not be read. Topology and Alerts read the cluster on their own, so they may still answer."
          actions={
            <>
              <ActionLink link={clusterLink(clusterId, 'Open Topology', 'topology')} />
              <ActionLink link={clusterLink(clusterId, 'Open Alerts', 'alerts')} />
            </>
          }
        />
      </Page>
    );
  }
  if (!data) return null;
  return (
    <Page>
      <PageHeader title="Overview" meta={`${data.system.name} · as of ${clockLabel(data.asOf)}`} />
      {isError ? (
        <Notice
          tone="warning"
          title="Not current"
          action={
            <Button variant="default" size="xs" loading={isFetching} onClick={() => void refetch()}>
              Retry
            </Button>
          }
        >
          The overview could not be refreshed at {clockLabel(errorUpdatedAt)}. It shows what was read at{' '}
          {clockLabel(data.asOf)}.
        </Notice>
      ) : null}
      <Loaded overview={data} />
    </Page>
  );
}
