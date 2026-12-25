import { Fragment } from 'react';
import { Button, Text } from '@mantine/core';

import type { Column } from '../../ui/table/index.ts';
import { useEstateClusters } from '../../kernel/clusters/estateClusters.ts';
import { useEnvironments } from '../clusters/index.ts';
import { contentText, eventsText, stateOf, type NoticeRoute, type Told } from './approvalNotices.ts';
import classes from './ApprovalNotices.module.css';
import { kindLabel } from './channelKinds.ts';

/** The environments and clusters a route can name, and what its ids stand for, also of one that is gone. */
export interface Names {
  environments: { value: string; label: string }[];
  clusters: { value: string; label: string }[];
  environment: (id: string) => string;
  cluster: (id: string) => string;
}

export function useNames(): Names {
  const environmentList = useEnvironments();
  const clusterList = useEstateClusters();
  const environments = (environmentList.data ?? []).map(({ id, name }) => ({ value: id, label: name }));
  const clusters = (clusterList.data ?? []).map(({ id, name }) => ({ value: id, label: name }));
  // Nothing is called unknown before the names have been read.
  const nameIn = (list: Names['clusters'], loading: boolean, id: string, unknown: string) =>
    list.find(({ value }) => value === id)?.label ?? (loading ? '…' : `${unknown} ${id.slice(-6)}`);
  return {
    environments,
    clusters,
    environment: (id) => nameIn(environments, environmentList.isLoading, id, 'Unknown environment'),
    cluster: (id) => nameIn(clusters, clusterList.isPending, id, 'Unknown cluster'),
  };
}

function aboutText({ environmentIds, clusterIds }: NoticeRoute, names: Names): string {
  const environments = environmentIds.map(names.environment).join(', ');
  const clusters = clusterIds.map(names.cluster).join(', ');
  if (environments && clusters) return `${clusters}, while in ${environments}`;
  return clusters || environments || 'Everything';
}

/** Names in a row, each on one line: a name such as us-east-kafka never breaks at its hyphens. */
function About({ text }: Readonly<{ text: string }>) {
  return text.split(', ').map((name, i, all) => (
    <Fragment key={name}>
      <span className={classes.name}>{i < all.length - 1 ? `${name},` : name}</span>{' '}
    </Fragment>
  ));
}

function State({ row }: Readonly<{ row: Told }>) {
  const { word, more, tone } = stateOf(row);
  return (
    <>
      <span className={row.route ? classes.state : classes.nothing} data-tone={tone}>
        {word}
      </span>
      {more ? (
        <Text size="xs" c="dimmed">
          {more}
        </Text>
      ) : null}
    </>
  );
}

interface Controls {
  canWrite: boolean;
  onEdit: (row: Told) => void;
}

export function noticeColumns(names: Names, { canWrite, onEdit }: Controls): Column<Told>[] {
  return [
    {
      id: 'channel',
      header: 'Channel',
      accessor: ({ channel }) => channel.name,
      cell: ({ channel }) => (
        <>
          {channel.name}
          <Text size="xs" c="dimmed">
            {kindLabel(channel.kind)}
          </Text>
        </>
      ),
      kind: 'text',
      priority: 'essential',
      wrap: true,
      min: 16,
      max: 32,
    },
    {
      id: 'state',
      header: 'State',
      accessor: (row) => stateOf(row).word,
      cell: (row) => <State row={row} />,
      kind: 'text',
      priority: 'essential',
      wrap: true,
      max: 32,
    },
    {
      id: 'events',
      header: 'When a request',
      accessor: ({ route }) => (route ? eventsText(route.events) : ''),
      cell: ({ route }) =>
        route ? (
          <>
            {eventsText(route.events)}
            <Text size="xs" c="dimmed">
              {contentText(route.content)}
            </Text>
          </>
        ) : null,
      kind: 'text',
      priority: 'essential',
      wrap: true,
      max: 44,
    },
    {
      id: 'about',
      header: 'About',
      accessor: ({ route }) => (route ? aboutText(route, names) : ''),
      cell: ({ route }) => (route ? <About text={aboutText(route, names)} /> : null),
      kind: 'text',
      priority: 'high',
      wrap: true,
      max: 28,
    },
    {
      id: 'actions',
      header: 'Actions',
      accessor: ({ route }) => (route ? 'Change…' : 'Choose…'),
      cell: (row) => (
        <Button
          variant="default"
          size="xs"
          disabled={!canWrite}
          onClick={() => onEdit(row)}
          aria-label={`${row.route ? 'Change' : 'Choose'} what ${row.channel.name} is told`}
        >
          {row.route ? 'Change…' : 'Choose…'}
        </Button>
      ),
      kind: 'status',
      min: 11,
      priority: 'essential',
    },
  ];
}
