import { Button, Group } from '@mantine/core';
import { Link, useParams } from '@tanstack/react-router';

import { NotRefreshed } from '../../kernel/api/NotRefreshed.tsx';
import { unreadable } from '../../kernel/api/unreadable.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { useServerNow } from '../../kernel/time/time.ts';
import { partitionColumns } from '../../kernel/backlog/partitionColumns.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import linkClasses from '../../ui/InlineLink.module.css';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import { ClusterListGaps, ShortListEmpty } from '../clusters/index.ts';
import { useGroup, type GroupMember } from './api.ts';
import { GroupDelete } from './GroupDelete.tsx';
import { useResetGate } from './resetGate.ts';
import { stateWords, typeWords } from './words.ts';

const MEMBER_COLUMNS: Column<GroupMember>[] = [
  { id: 'id', header: 'Member', accessor: (m) => m.id, kind: 'identifier', priority: 'essential' },
  { id: 'client', header: 'Client id', accessor: (m) => m.clientId, kind: 'identifier', priority: 'high' },
  { id: 'host', header: 'Host', accessor: (m) => m.host, kind: 'code', priority: 'high' },
  {
    id: 'assignments',
    header: 'Assigned partitions',
    short: 'Assigned',
    accessor: (m) => m.assignments.join(', '),
    kind: 'text',
    priority: 'high',
    wrap: true,
  },
];

/**
 * One consumer group: its state, the position of every partition it reads, its members, and the way to reset
 * its offsets. A partition whose lag could not be read says why instead of showing 0; a topic deleted so recently
 * that Kafka has not yet removed the group's offsets for it is said to be deleted.
 */
export function GroupView() {
  const { clusterId, group: groupId } = useParams({ strict: false }) as { clusterId: string; group: string };
  const group = useGroup(clusterId, groupId);
  const now = useServerNow(5_000);
  const gate = useResetGate(clusterId, group.data);
  const columns = partitionColumns();

  const header = (
    <PageHeader
      title={groupId}
      meta={
        <Link to={`/clusters/${clusterId}/kafka/groups`} className={linkClasses.link}>
          All groups
        </Link>
      }
      description={
        group.data ? (
          <>
            Sampled <Ago at={group.data.sampledAt} now={now} />
          </>
        ) : undefined
      }
      actions={
        <Group gap="sm">
          <GroupDelete clusterId={clusterId} groupId={groupId} group={group.data} unavailable={group.isError} />
          <PermissionGate verdict={gate} what="resetting this group's offsets">
            {gate.kind === 'blocked' || !group.data ? (
              <Button disabled>Reset offsets…</Button>
            ) : (
              <Button component={Link} to={`/clusters/${clusterId}/kafka/groups/${encodeURIComponent(groupId)}/reset`}>
                Reset offsets…
              </Button>
            )}
          </PermissionGate>
        </Group>
      }
    />
  );

  if (unreadable(group)) {
    return (
      <Page>
        {header}
        <ErrorState error={group.error} onRetry={() => void group.refetch()} />
      </Page>
    );
  }
  if (!group.data) {
    return (
      <Page>
        {header}
        <LoadingState label="Loading the group" blockSize="12rem" />
      </Page>
    );
  }
  const data = group.data;
  const state = stateWords(data.state);
  const gaps = data.gaps ?? [];
  const noTopics = data.topics.length === 0;
  return (
    <Page>
      {header}
      <NotRefreshed query={group} />
      {data.readOnly ? (
        <Notice tone="info" title="Its offsets cannot be changed here">
          {data.readOnly}
        </Notice>
      ) : null}
      <DescriptionList
        label="The group"
        columns={2}
        items={[
          { term: 'Type', value: typeWords(data.type) },
          { term: 'State', value: <StatusBadge tone={state.tone}>{state.text}</StatusBadge> },
          { term: 'Members', value: String(data.members.length) },
          { term: 'Topics', value: String(data.topics.length) },
        ]}
      />

      <Section title="Partitions" description="Where the group is in each partition it holds an offset for.">
        <ClusterListGaps clusterId={clusterId} gaps={gaps} empty={noTopics} />
        {noTopics && gaps.length > 0 ? (
          <ShortListEmpty gaps={gaps} nouns="offsets" />
        ) : noTopics ? (
          <EmptyState
            kind="empty"
            title="This group holds no offsets"
            description="It has not committed an offset to any topic."
          />
        ) : (
          <>
            {data.topics.map((topic) => (
              <Section key={topic.topic} headingLevel={3} title={topic.topic}>
                {topic.deleted ? (
                  <Notice tone="warning" title="This topic was deleted">
                    Kafka deletes the group's committed offsets for {topic.topic} with the topic. These rows are what
                    the group last committed, until every broker has the change. If the topic is created again, the
                    group starts from its reset policy.
                  </Notice>
                ) : null}
                <DataTable
                  variant="static"
                  label={`${topic.topic} partitions`}
                  storageKey="kafka.group.partitions"
                  columns={columns}
                  data={topic.partitions}
                  rowKey={(p) => String(p.partition)}
                  height={{ maxRows: 12 }}
                  empty={null}
                />
              </Section>
            ))}
          </>
        )}
      </Section>

      <Section title="Members">
        <DataTable
          variant="static"
          label="Group members"
          storageKey="kafka.group.members"
          columns={MEMBER_COLUMNS}
          data={data.members}
          rowKey={(m) => m.id}
          height={{ maxRows: 12 }}
          empty={
            <EmptyState
              kind="empty"
              title="No member is connected"
              description="An empty group has no consumer attached. Its offsets can be reset."
            />
          }
        />
      </Section>
    </Page>
  );
}
