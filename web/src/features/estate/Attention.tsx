import { useMemo, useState } from 'react';
import { Link } from '@tanstack/react-router';
import { Button, Text, VisuallyHidden } from '@mantine/core';

import { formatInZone } from '../../kernel/metrics/axis.ts';
import { absoluteLabel, elapsedLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { Column } from '../../ui/table/index.ts';
import type { EstateOverview } from './api.ts';
import classes from './Attention.module.css';
import { verdictSentence, type AttentionRowData } from './attentionVerdict.ts';
import { Panel } from './Panel.tsx';
import { SystemMark } from './SystemMark.tsx';

export type { AttentionRowData } from './attentionVerdict.ts';

type Tone = 'neutral' | 'warning' | 'danger';

/** Rows shown before "Show N more". */
const ROWS = 8;

const keyOf = (i: AttentionRowData) => `${i.kind}:${i.clusterId ?? ''}:${i.target.view}:${i.target.id}:${i.subject}`;

/** A finding's severity as a word: a cluster nobody answers is unreachable, not merely critical. */
function severityOf(item: AttentionRowData): { word: string; tone: Tone } {
  if (item.kind === 'CLUSTER_UNREACHABLE') return { word: 'Unreachable', tone: 'danger' };
  if (item.severity === 'critical') return { word: 'Critical', tone: 'danger' };
  if (item.severity === 'warning') return { word: 'Warning', tone: 'warning' };
  return { word: 'Notice', tone: 'neutral' };
}

/** Where an item opens: the alerts of its cluster, the cluster, or the held operation. */
function Open({ item }: Readonly<{ item: AttentionRowData }>) {
  const label = `Open ${item.subject}`;
  const { view, id } = item.target;
  if (view === 'alerts') {
    return (
      <Link to="/alerts" search={{ cluster: id }} className={linkClasses.link} aria-label={label}>
        Open
      </Link>
    );
  }
  const to = view === 'cluster' ? `/clusters/${id}` : `/approvals/${id}`;
  return (
    <Link to={to} className={linkClasses.link} aria-label={label}>
      Open
    </Link>
  );
}

/** How long a finding has stood, in words and the time of day. A start this server only first saw says so. */
function sinceText(item: AttentionRowData, now: number): string {
  if (!item.since) return 'Since unknown';
  const ms = Date.parse(item.since);
  if (Number.isNaN(ms)) return 'Since unknown';
  const lead = item.sinceKind === 'FIRST_SEEN' ? 'Seen ' : '';
  return `${lead}${elapsedLabel(now - ms)} · ${formatInZone(ms, 'HH:mm')}`;
}

function Since({ item, now }: Readonly<{ item: AttentionRowData; now: number }>) {
  const text = sinceText(item, now);
  if (!item.since || text === 'Since unknown') return <span className={classes.since}>{text}</span>;
  const at = formatInZone(Date.parse(item.since), 'HH:mm');
  return (
    <time className={classes.since} dateTime={item.since} title={absoluteLabel(item.since)}>
      <span aria-hidden>{text}</span>
      <VisuallyHidden component="span">
        {item.sinceKind === 'FIRST_SEEN' ? `Seen since ${at}, the first time this server saw it` : `Since ${at}`}
      </VisuallyHidden>
    </time>
  );
}

/**
 * What needs attention across the estate, first on the Dashboard and never filtered: a verdict sentence, then one
 * row per finding, worst first as the server sorts them. "Nothing needs attention" is said only of a read that was
 * whole; of a partial one the panel names what could not be read instead, because an empty list there is an absence,
 * not a fact.
 *
 * <p>A refresh changes nothing but text: a finding that arrives is announced through a polite live region and
 * carries the word "New" until the next refresh, and never animates. "Show N more" keeps focus on its control, which
 * becomes "Hide".
 */
export function Attention({
  overview,
  now,
  environmentNames,
}: Readonly<{
  overview: EstateOverview;
  now: number;
  /** Environment names by id, shown dimmed beside a cluster; absent until the overview carries them. */
  environmentNames?: ReadonlyMap<string, string>;
}>) {
  useDisplayZone();
  const items: AttentionRowData[] = overview.attention.items;
  const { truncated } = overview.attention;
  const [expanded, setExpanded] = useState(false);

  // Which findings arrived since the read before: derived while rendering, from the previous read's keys.
  const keys = items.map(keyOf);
  const [seen, setSeen] = useState<{ asOf: string; known: Set<string> | null; arrived: Set<string> }>({
    asOf: overview.asOf,
    known: new Set(keys),
    arrived: new Set(),
  });
  let arrived = seen.arrived;
  if (seen.asOf !== overview.asOf) {
    arrived = new Set(seen.known ? keys.filter((k) => !seen.known?.has(k)) : []);
    setSeen({ asOf: overview.asOf, known: new Set(keys), arrived });
  }

  const environmentOf = useMemo(() => {
    const byCluster = new Map<string, string>();
    for (const { clusters } of overview.systems) {
      for (const c of clusters) {
        const name = c.environmentId ? environmentNames?.get(c.environmentId) : undefined;
        if (name) byCluster.set(c.id, name);
      }
    }
    return byCluster;
  }, [overview.systems, environmentNames]);

  const systemOf = useMemo(() => {
    const byCluster = new Map<string, { id: string; name: string }>();
    for (const { system, clusters } of overview.systems) {
      for (const c of clusters) byCluster.set(c.id, system);
    }
    return byCluster;
  }, [overview.systems]);

  const columns = useMemo<Column<AttentionRowData>[]>(
    () => [
      {
        id: 'severity',
        header: 'Severity',
        accessor: (i) => severityOf(i).word,
        cell: (i) => <StatusBadge tone={severityOf(i).tone}>{severityOf(i).word}</StatusBadge>,
        kind: 'status',
        badge: true,
        priority: 'essential',
      },
      {
        id: 'subject',
        header: 'Cluster',
        description: 'The cluster a finding is about; a held operation names the installation',
        accessor: (i) => i.subject,
        cell: (i) => {
          const env = i.clusterId ? environmentOf.get(i.clusterId) : undefined;
          const system = i.clusterId ? systemOf.get(i.clusterId) : undefined;
          return (
            <span className={classes.cluster}>
              {arrived.has(keyOf(i)) ? <StatusBadge tone="info">New</StatusBadge> : null}
              {system ? <SystemMark system={system} /> : null}
              {i.clusterId ? (
                <Link to={`/clusters/${i.clusterId}`} className={linkClasses.link}>
                  {i.subject}
                </Link>
              ) : (
                <span>{i.subject}</span>
              )}
              {env ? <span className={classes.env}>{env}</span> : null}
            </span>
          );
        },
        kind: 'identifier',
        priority: 'essential',
      },
      { id: 'cause', header: 'Cause', accessor: (i) => i.words, kind: 'text', priority: 'essential', wrap: true },
      {
        id: 'since',
        header: 'Since',
        description:
          'When the finding started. Seen means the first time this server saw it, so it may be later than the start',
        accessor: (i) => sinceText(i, now),
        cell: (i) => <Since item={i} now={now} />,
        kind: 'time',
        priority: 'high',
      },
      {
        id: 'open',
        header: 'Open',
        accessor: (i) => i.subject,
        cell: (i) => <Open item={i} />,
        kind: 'status',
        priority: 'essential',
      },
    ],
    [arrived, environmentOf, systemOf, now],
  );

  const total = items.length + truncated;
  const reasons = overview.partialReasons.join(' ');
  const clusters = overview.totals.clusters;
  const shown = expanded ? items : items.slice(0, ROWS);
  const hidden = items.length - ROWS;

  let body;
  if (items.length > 0) {
    body = (
      <>
        <Text component="p" size="sm" className={classes.verdict}>
          {verdictSentence(items, truncated)}
        </Text>
        {overview.partial ? (
          <Notice tone="warning" title="Part of the estate could not be read">
            {reasons || 'Some clusters did not answer, so this list may be missing findings.'}
          </Notice>
        ) : null}
        <DataTable
          variant="static"
          label="Needs attention"
          columns={columns}
          data={shown}
          rowKey={keyOf}
          columnsMenu={false}
          empty={
            <EmptyState
              kind="empty"
              title="No findings"
              description="Nothing in the estate needs attention. Findings appear here as clusters report them."
            />
          }
        />
        {hidden > 0 ? (
          <Button
            variant="default"
            size="xs"
            className={classes.more}
            aria-expanded={expanded}
            onClick={() => setExpanded((e) => !e)}
          >
            {expanded ? 'Hide' : `Show ${hidden} more`}
          </Button>
        ) : null}
        {truncated > 0 ? (
          <Text size="sm" c="dimmed">
            {truncated} more {truncated === 1 ? 'finding is' : 'findings are'} not listed. Open Alerts or a cluster to
            see the rest.
          </Text>
        ) : null}
      </>
    );
  } else if (overview.partial) {
    body = (
      <Text size="sm">
        Nothing reported needs attention, but the read is incomplete{reasons ? `: ${reasons}` : '.'}
      </Text>
    );
  } else {
    body = (
      <Text size="sm">
        Nothing needs attention across {clusters} {clusters === 1 ? 'cluster' : 'clusters'}.
      </Text>
    );
  }

  const newOnes = items.filter((i) => arrived.has(keyOf(i)));
  return (
    <Panel
      title="Needs attention"
      about="Every finding across the clusters you may read, worst first. This list is never filtered; the filters below narrow the clusters only."
      bound={items.length > 0 ? `${shown.length} of ${total}` : undefined}
      to="/alerts"
      linkLabel="Alerts"
    >
      <VisuallyHidden role="status" aria-live="polite" aria-atomic>
        {newOnes.length > 0
          ? `${newOnes.length} new ${newOnes.length === 1 ? 'finding' : 'findings'}: ${newOnes.map((i) => i.subject).join(', ')}`
          : ''}
      </VisuallyHidden>
      {body}
    </Panel>
  );
}
