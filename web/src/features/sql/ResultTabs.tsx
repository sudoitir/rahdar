import { useState, type ReactNode } from 'react';
import { Tabs } from '@mantine/core';

import type { SearchClusterEvent } from './api.ts';
import classes from './ResultTabs.module.css';
import { formatNumber } from '../../ui/number.ts';
import { TabsRow } from '../../ui/TabsRow.tsx';

export type ResultTab = 'messages' | 'chart' | 'outcome' | 'plan';

/**
 * Clusters that did not give a full answer: failed, partial or not searched. Not supported is a fact, not a problem, and
 * neither is a cluster whose FROM matched nothing: it was asked and has nothing by that name.
 */
export function problemCount(clusters: readonly SearchClusterEvent[]): number {
  return clusters.filter(
    (c) =>
      c.state === 'FAILED' ||
      c.state === 'PARTIAL' ||
      (c.state === 'NOT_SEARCHED' && c.reason !== 'UNMATCHED' && c.reason !== 'NO_COLUMN') ||
      (c.state === 'COMPLETE' && c.notices.some((n) => n.code === 'BROWSE_WINDOW')),
  ).length;
}

/**
 * The four views of a result (design 2.5). A COUNT query opens on Chart, which is its answer; the tab the operator picks
 * is local state and stays while the rows keep arriving. Only the selected panel is mounted.
 */
export function ResultTabs({
  count,
  matched,
  total = null,
  clusters,
  value,
  onChange,
  messages,
  chart,
  outcome,
  plan,
}: Readonly<{
  /** Whether the statement is a COUNT, which adds the Chart tab and makes it the default. */
  count: boolean;
  /** The rows the grid holds, so the tab says what is on screen. */
  matched: number;
  /** The rows before the view filter, when the grid shows fewer: the tab then says "0 of 200". */
  total?: number | null;
  clusters: readonly SearchClusterEvent[];
  /** Controlled when the page wants to open a tab itself, as Details does. */
  value?: ResultTab;
  onChange?: (tab: ResultTab) => void;
  messages: ReactNode;
  chart: ReactNode;
  outcome: ReactNode;
  plan: ReactNode;
}>) {
  const [own, setOwn] = useState<ResultTab | null>(null);
  const fallback: ResultTab = count ? 'chart' : 'messages';
  const picked = value ?? own;
  const active = picked === 'chart' && !count ? fallback : (picked ?? fallback);
  const problems = problemCount(clusters);
  return (
    <Tabs
      value={active}
      onChange={(v) => {
        const next = v as ResultTab;
        setOwn(next);
        onChange?.(next);
      }}
      keepMounted={false}
      className={classes.tabs}
    >
      <TabsRow label="Result views">
        {count ? (
          <Tabs.Tab value="chart">Chart</Tabs.Tab>
        ) : (
          <Tabs.Tab value="messages">
            {total !== null && total !== matched
              ? `Messages ${formatNumber(matched)} of ${formatNumber(total)}`
              : `Messages ${formatNumber(matched)}`}
          </Tabs.Tab>
        )}
        <Tabs.Tab
          value="outcome"
          aria-label={
            problems > 0 ? `Outcome ${clusters.length}, ${problems} problem${problems === 1 ? '' : 's'}` : undefined
          }
        >
          {`Outcome ${clusters.length}`}
          {problems > 0 ? <span className={classes.dot} aria-hidden /> : null}
        </Tabs.Tab>
        <Tabs.Tab value="plan">Plan</Tabs.Tab>
      </TabsRow>
      <Tabs.Panel value="messages" className={classes.panel}>
        {messages}
      </Tabs.Panel>
      <Tabs.Panel value="chart" className={classes.panel}>
        {chart}
      </Tabs.Panel>
      <Tabs.Panel value="outcome" className={classes.panel}>
        {outcome}
      </Tabs.Panel>
      <Tabs.Panel value="plan" className={classes.panel}>
        {plan}
      </Tabs.Panel>
    </Tabs>
  );
}
