import { useEffect, useRef } from 'react';
import { Link } from '@tanstack/react-router';
import { Text } from '@mantine/core';

import linkClasses from '../../ui/InlineLink.module.css';
import { Notice } from '../../ui/Notice.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import type { EstateAttentionItem, EstateOverview } from './api.ts';
import classes from './Overview.module.css';

const SEVERITY: Record<EstateAttentionItem['severity'], { word: string; tone: 'neutral' | 'warning' | 'danger' }> = {
  critical: { word: 'Critical', tone: 'danger' },
  warning: { word: 'Warning', tone: 'warning' },
  info: { word: 'Notice', tone: 'neutral' },
};

const keyOf = (i: EstateAttentionItem) => `${i.kind}:${i.target.view}:${i.target.id}:${i.subject}`;

/** Where an item opens: the alerts of its cluster, the cluster, or the held operation. */
function Open({ item }: Readonly<{ item: EstateAttentionItem }>) {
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

/**
 * What needs attention across the estate, one row per finding. "Nothing needs attention" is said only of a read
 * that was whole; of a partial one the strip names what could not be read instead, because an empty list there is
 * an absence, not a fact. A row that arrives while the page is open fades in; the first read and a refresh
 * change nothing but their text.
 */
export function AttentionStrip({ overview }: Readonly<{ overview: EstateOverview }>) {
  const { items, truncated } = overview.attention;
  const known = useRef<Set<string> | null>(null);
  const keys = items.map(keyOf);
  const arrived = new Set(known.current ? keys.filter((k) => !known.current?.has(k)) : []);
  useEffect(() => {
    known.current = new Set(keys);
  });

  const clusters = overview.totals.clusters;
  const reasons = overview.partialReasons.join(' ');
  let body;
  if (items.length > 0) {
    body = (
      <ul className={classes.list}>
        {items.map((item, i) => (
          <li key={keys[i]} className={classes.row} data-new={arrived.has(keys[i]) || undefined}>
            <span className={classes.subject}>{item.subject}</span>
            <StatusBadge tone={SEVERITY[item.severity].tone}>{SEVERITY[item.severity].word}</StatusBadge>
            <span className={classes.words}>{item.words}</span>
            <Open item={item} />
          </li>
        ))}
      </ul>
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
  return (
    <Section title="Needs attention">
      {items.length > 0 && overview.partial ? (
        <Notice tone="warning" title="Part of the estate could not be read">
          {reasons || 'Some clusters did not answer, so this list may be missing findings.'}
        </Notice>
      ) : null}
      {body}
      {truncated > 0 ? (
        <Text size="sm" c="dimmed">
          {truncated} more {truncated === 1 ? 'finding is' : 'findings are'} not shown. Open a cluster to see its own.
        </Text>
      ) : null}
    </Section>
  );
}
