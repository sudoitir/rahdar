import { Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import linkClasses from '../../ui/InlineLink.module.css';
import type { Column } from '../../ui/table/index.ts';
import type { PartitionRow, ReplicaOnBroker } from './placement.ts';
import { formatNumber } from '../../ui/number.ts';

const reported = (value: number | null): string => (value == null ? 'Not reported' : formatNumber(value));

/** One replica, in place: broker, bytes on this broker, offset lag, and future when it is one. */
function replicaLine(replica: ReplicaOnBroker, gap: Gap): string {
  const bytes =
    replica.bytes == null ? `bytes on this broker ${gap}` : `${formatNumber(replica.bytes)} bytes on this broker`;
  const lag = replica.offsetLag == null ? `offset lag ${gap}` : `offset lag ${formatNumber(replica.offsetLag)}`;
  const future = replica.future ? ', future' : '';
  return `Broker ${replica.broker}, ${bytes}, ${lag}${future}`;
}

/** Why a size or a lag is missing: the account may not read the log directories, or the figure was not reported. */
type Gap = 'not readable' | 'not reported';
const gapOf = (row: PartitionRow): Gap => (isLogDirRefusal(row.logDirsUnavailable) ? 'not readable' : 'not reported');

/** The same facts, short enough that two replicas fit on the grid's one line. The long form is the reveal. */
function replicaCompact(replica: ReplicaOnBroker, gap: Gap): string {
  const bytes = replica.bytes == null ? `size ${gap}` : `${formatNumber(replica.bytes)} bytes`;
  const lag = replica.offsetLag == null ? `lag ${gap}` : `lag ${formatNumber(replica.offsetLag)}`;
  return `${replica.broker}: ${bytes}, ${lag}${replica.future ? ', future' : ''}`;
}

function replicasInOrder(row: PartitionRow): ReplicaOnBroker[] {
  const byBroker = new Map(row.replicasOnBroker.map((replica) => [replica.broker, replica]));
  const listed = row.replicas.length > 0 ? row.replicas : row.replicasOnBroker.map((replica) => replica.broker);
  return listed.map((broker) => byBroker.get(broker) ?? { broker, bytes: null, offsetLag: null, future: false });
}

/** Replica lines in the cluster's order. The leader is not moved to the front. */
export function replicaLines(row: PartitionRow): string[] {
  const gap = gapOf(row);
  return replicasInOrder(row).map((replica) => replicaLine(replica, gap));
}

/** The tiered offset, or the reason it is absent. Never a blank and never a stand-in zero. */
export function tieredWords(row: PartitionRow): string {
  if (row.tieredOffset != null) return formatNumber(row.tieredOffset);
  if (row.tieredOffsetReason) return row.tieredOffsetReason;
  return 'Not reported';
}

/** A log-directory miss that is Kafka refusing the account, as opposed to a broker that did not answer. */
export const isLogDirRefusal = (miss: string | null | undefined): boolean => /^refused/i.test(miss ?? '');

/** What stands where a figure could not be read: a refusal reads "Not readable", any other gap "Not reported". */
const unread = (row: PartitionRow): string =>
  isLogDirRefusal(row.logDirsUnavailable) ? 'Not readable' : 'Not reported';

/** The same log-directory miss is named once, however many rows carry it. */
export function logDirMisses(rows: readonly PartitionRow[]): string[] {
  const seen = new Set<string>();
  const misses: string[] = [];
  for (const row of rows) {
    const miss = row.logDirsUnavailable;
    if (!miss || seen.has(miss)) continue;
    seen.add(miss);
    misses.push(miss);
  }
  return misses;
}

const brokers = (ids: readonly number[]): string => (ids.length === 0 ? 'None' : ids.join(', '));

/** One line. The grid row is a fixed height, so a second line is clipped and the operator never sees it. */
function leaderWords(row: PartitionRow): string {
  const who = row.leader == null ? 'No leader' : `Broker ${row.leader}`;
  return row.preferredLeader ? who : `${who}. The preferred leader is not leading.`;
}

/** Placement columns. Eligible leaders are included only when the page's rows keep that field. */
export function partitionColumns(options: {
  clusterId?: string;
  showTopic: boolean;
  showEligible: boolean;
}): Column<PartitionRow>[] {
  const topic: Column<PartitionRow>[] = options.showTopic
    ? [
        {
          id: 'topic',
          header: 'Topic',
          accessor: (row) => row.topic,
          cell: (row) =>
            options.clusterId ? (
              <Link
                to={`/clusters/${options.clusterId}/kafka/topics/${encodeURIComponent(row.topic)}`}
                className={linkClasses.link}
              >
                {row.topic}
              </Link>
            ) : (
              row.topic
            ),
          kind: 'identifier',
          priority: 'essential',
        },
      ]
    : [];
  const eligible: Column<PartitionRow>[] = options.showEligible
    ? [
        {
          id: 'eligible',
          header: 'Eligible leaders',
          accessor: (row) => {
            const leaders = row.eligibleLeaderReplicas;
            if (leaders == null) return 'Not kept';
            return leaders.length === 0 ? 'None' : leaders.join(', ');
          },
          kind: 'text',
          priority: 'essential',
        },
      ]
    : [];
  return [
    ...topic,
    {
      id: 'partition',
      header: 'Partition',
      accessor: (row) => String(row.partition),
      kind: 'number',
      priority: 'essential',
    },
    {
      id: 'leader',
      header: 'Leader',
      accessor: leaderWords,
      cell: (row) =>
        row.preferredLeader || row.leader == null ? leaderWords(row) : `Broker ${row.leader}, not preferred`,
      kind: 'text',
      priority: 'essential',
    },
    {
      id: 'replicas',
      header: 'Replicas',
      description: 'Broker order, bytes on this broker, offset lag, and future when the replica is one',
      accessor: (row) => replicaLines(row).join(' · '),
      cell: (row) =>
        replicasInOrder(row)
          .map((replica) => replicaCompact(replica, gapOf(row)))
          .join(' · '),
      kind: 'text',
      max: 72,
      grow: true,
      priority: 'essential',
    },
    {
      id: 'isr',
      header: 'In sync',
      accessor: (row) => brokers(row.inSyncReplicas),
      kind: 'text',
      priority: 'high',
    },
    {
      id: 'offline',
      header: 'Offline',
      accessor: (row) => brokers(row.offlineReplicas),
      kind: 'text',
      priority: 'high',
    },
    {
      id: 'start',
      header: 'Log start',
      accessor: (row) => reported(row.logStartOffset),
      kind: 'number',
      priority: 'low',
    },
    {
      id: 'end',
      header: 'Log end',
      accessor: (row) => reported(row.logEndOffset),
      kind: 'number',
      priority: 'high',
    },
    {
      id: 'bytes',
      header: 'Leader bytes',
      description: 'Bytes of the leader replica on its broker, not a record count',
      accessor: (row) => (row.sizeBytes == null ? unread(row) : `${formatNumber(row.sizeBytes)} bytes`),
      cell: (row) =>
        row.sizeBytes == null ? (
          <Text component="span" inherit c="dimmed">
            {unread(row)}
          </Text>
        ) : (
          `${formatNumber(row.sizeBytes)} bytes`
        ),
      kind: 'number',
      priority: 'high',
    },
    {
      id: 'tiered',
      header: 'Tiered offset',
      description: 'The tiered offset, or why there is none',
      accessor: tieredWords,
      kind: 'text',
      priority: 'essential',
    },
    {
      id: 'local',
      header: 'Local log start',
      accessor: (row) => reported(row.localLogStartOffset),
      kind: 'number',
      priority: 'low',
    },
    ...eligible,
  ];
}
