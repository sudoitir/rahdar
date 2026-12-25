import type { ReactNode } from 'react';
import { Button, Text } from '@mantine/core';

import { NotRefreshed } from '../../../kernel/api/NotRefreshed.tsx';
import { unreadable } from '../../../kernel/api/unreadable.ts';
import { pluginCluster } from '../../../kernel/clusters/estateClusters.ts';
import { useTitlePart } from '../../../kernel/shell/pageTitle.ts';
import { absoluteLabel, elapsedLabel, useServerNow } from '../../../kernel/time/time.ts';
import { useDisplayZone } from '../../../kernel/time/timezone.ts';
import { DescriptionList, type DescriptionItem } from '../../../ui/DescriptionList.tsx';
import { ErrorState } from '../../../ui/ErrorState.tsx';
import { LoadingState } from '../../../ui/LoadingState.tsx';
import { Notice } from '../../../ui/Notice.tsx';
import { Page } from '../../../ui/Page.tsx';
import { PageHeader } from '../../../ui/PageHeader.tsx';
import { Section } from '../../../ui/Section.tsx';
import { useCheckNow, usePluginCluster, type PluginClusterDetail } from './api.ts';
import { factItems } from './KindCheck.tsx';
import { PluginUnavailableNotice } from './PluginUnavailableNotice.tsx';

/** What is wrong and since when, in one sentence; nothing while the cluster is well. */
function Trouble({ detail, now }: Readonly<{ detail: PluginClusterDetail; now: number }>) {
  const { summary } = detail;
  if (summary.pluginState !== 'RUNNING' || !summary.health || summary.health === 'OK') return null;
  const since = detail.healthChangedAt ? ` for ${elapsedLabel(now - Date.parse(detail.healthChangedAt))}` : '';
  return (
    <Notice
      tone={summary.health === 'DEGRADED' ? 'warning' : 'danger'}
      title={`${pluginCluster(summary).healthWord}${since}`}
    >
      {summary.cause ?? 'The service gave no reason.'}
    </Notice>
  );
}

function leadFacts(detail: PluginClusterDetail, now: number): DescriptionItem[] {
  const { summary, checkMillis } = detail;
  const ago = (at: string) => `${elapsedLabel(now - Date.parse(at))} ago`;
  return [
    { term: 'Health', value: pluginCluster(summary).healthWord },
    { term: 'Version', value: summary.version ?? 'Not reported' },
    {
      term: 'Answered in',
      value: checkMillis === null || checkMillis === undefined ? 'Unavailable' : `${Math.round(checkMillis)} ms`,
    },
    {
      term: 'Last answer',
      value: summary.lastOkAt ? ago(summary.lastOkAt) : 'None yet',
      hint: summary.lastOkAt ? absoluteLabel(summary.lastOkAt) : undefined,
    },
    {
      term: 'Last check',
      value: summary.observedAt ? ago(summary.observedAt) : 'None yet',
      hint: summary.observedAt ? absoluteLabel(summary.observedAt) : undefined,
    },
  ];
}

/** The overview of a cluster whose kind a plugin adds: what is wrong first, then how it answers and what it says of itself. */
export function KindOverview({ clusterId }: Readonly<{ clusterId: string }>) {
  const cluster = usePluginCluster(clusterId);
  const check = useCheckNow(clusterId);
  const now = useServerNow();
  useDisplayZone();
  useTitlePart('cluster', cluster.data?.summary.name);

  let body: ReactNode;
  if (unreadable(cluster)) body = <ErrorState error={cluster.error} onRetry={() => void cluster.refetch()} />;
  else if (!cluster.data) body = <LoadingState label="Loading the cluster" blockSize="24rem" />;
  else {
    const detail = cluster.data;
    const facts = factItems(detail.facts);
    body = (
      <>
        <NotRefreshed query={cluster} />
        <PluginUnavailableNotice cluster={detail.summary} />
        <Trouble detail={detail} now={now} />
        {check.isError ? <ErrorState variant="inline" error={check.error} /> : null}
        {detail.summary.description ? <Text size="sm">{detail.summary.description}</Text> : null}
        <DescriptionList label="How it answers" across items={leadFacts(detail, now)} />
        {facts.length > 0 ? (
          <Section title={detail.summary.kindLabel}>
            <DescriptionList label={`What ${detail.summary.name} reports`} columns={2} items={facts} />
          </Section>
        ) : null}
      </>
    );
  }

  return (
    <Page>
      <PageHeader
        title="Overview"
        actions={
          cluster.data?.summary.pluginState === 'RUNNING' ? (
            <Button variant="default" loading={check.isPending} onClick={() => check.mutate()}>
              Check now
            </Button>
          ) : undefined
        }
      />
      {body}
    </Page>
  );
}
