import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';

import type { HistoryPage } from '../api/paging.ts';
import { turns } from '../api/inTurn.ts';
import { ApiError, clusterKey, request } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';
import { actionWords } from '../operations/words.ts';
import { formatNumber } from '../../ui/number.ts';
import type { ChartMoment } from './TimeChart.tsx';

type Schemas = components['schemas'];

const REFRESH_MS = 60_000;
/** Fewer than the server lets one user read at once, which leaves room for what the page is about. */
const inTurn = turns(2);
const TONES: Readonly<Record<string, ChartMoment['tone']>> = { CRITICAL: 'danger', WARNING: 'warning' };
/** Tried and refused: nothing changed. */
const NOT_DONE = new Set(['REFUSED']);
/** Searches: on record, but they change nothing. The server leaves out the same ones where it lists changes. */
const READS = new Set(['sql.query', 'sql.query.cluster', 'sql.sample', 'sql.tail']);

export interface MomentsOf {
  /** Whose alerts; none named is every cluster the viewer sees. */
  clusters?: readonly string[];
  /** Only what is about this subscription. */
  subscription?: string;
  /** Only what is about a subscription of such a name. */
  matches?: (name: string) => boolean;
  from: string;
  to: string;
  /** The time moves with the clock, so what happened is read again. */
  live?: boolean;
  enabled?: boolean;
}

/** Without the right to it nothing is asked again: the chart is whole without. */
const refused = (error: ApiError | null) => error?.status === 403 || error?.status === 404;
const again = (live: boolean | undefined) => (query: { state: { error: ApiError | null } }) =>
  live && !refused(query.state.error) ? REFRESH_MS : (false as const);
/** Too many reads at once is a matter of waiting. */
const retry = (count: number, error: ApiError) => error.status === 429 && count < 4;

/** What was read for another time is shown until this one is read, and never what was read about something else. */
const sameScope =
  <T>(scope: string) =>
  (before: T | undefined, query: { queryKey: readonly unknown[] } | undefined) =>
    query?.queryKey.at(-1) === scope ? before : undefined;

/** The same thing done over and over within this time is one mark, or a load of sent messages would bury the rest. */
const AGAIN_MS = 5 * 60_000;

/** The changes of an audit trail, newest first as it is read, as marks: `named` says what each was made to. */
export function changeMoments(
  trail: readonly Schemas['AuditEventView'][],
  named: boolean,
  open: (id: number) => void,
): ChartMoment[] {
  const runs: { first: Schemas['AuditEventView']; at: number; end: number; times: number; same: string }[] = [];
  for (const c of [...trail].reverse()) {
    // An answer to an alert changes no cluster, and one step of a change is told by the change.
    if (c.dryRun || c.parentId != null || c.targetType === 'ALERT') continue;
    if (NOT_DONE.has(c.outcome) || READS.has(c.action)) continue;
    const at = Date.parse(c.ts);
    const same = [c.action, c.targetName, c.username, c.outcome].join('|');
    const last = runs.at(-1);
    if (last?.same === same && at - last.end <= AGAIN_MS) {
      last.end = at;
      last.times++;
    } else runs.push({ first: c, at, end: at, times: 1, same });
  }
  return runs.map(({ first: c, at, times }) => ({
    key: `change-${c.id}`,
    at,
    kind: 'change',
    label: [
      actionWords(c.action),
      named ? (c.targetName ?? '') : '',
      times > 1 ? `${formatNumber(times)} times` : '',
      c.outcome === 'FAILURE' ? '(failed)' : '',
      c.username ? `by ${c.username}` : '',
    ]
      .filter(Boolean)
      .join(' '),
    open: () => open(c.id),
  }));
}

/**
 * What happened in the time of a chart: when alerts started, and, on a chart of one cluster, what people changed there.
 * What the viewer may not read is not marked. A chart is drawn without waiting for it.
 */
export function useChartMoments({
  clusters = [],
  subscription,
  matches,
  from,
  to,
  live,
  enabled = true,
}: MomentsOf): ChartMoment[] {
  const navigate = useNavigate();
  const asked = [...clusters].sort((a, b) => a.localeCompare(b));
  const about = JSON.stringify([asked, subscription ?? null]);
  const alerts = useQuery<Schemas['AlertStartsView'], ApiError>({
    queryKey: ['alerts', 'started', from, to, about],
    queryFn: () => {
      const search = new URLSearchParams({ from, to });
      for (const id of asked) search.append('cluster', id);
      if (subscription) search.set('subscription', subscription);
      return inTurn(() => request(`/alerts/started?${search.toString()}`));
    },
    enabled,
    refetchInterval: again(live),
    retry,
    placeholderData: sameScope(about),
  });
  const only = clusters.length === 1 ? clusters[0] : undefined;
  const changes = useQuery<HistoryPage<Schemas['AuditEventView']>, ApiError>({
    queryKey: clusterKey(only ?? '', 'audit', 'marks', from, to, only ?? ''),
    queryFn: () =>
      inTurn(() => request(`/clusters/${only}/audit?${new URLSearchParams({ from, to, size: '200' }).toString()}`)),
    enabled: enabled && only !== undefined,
    refetchInterval: again(live),
    retry,
    placeholderData: sameScope(only ?? ''),
  });
  const [started, changed] = [alerts.data, only ? changes.data : undefined];
  return useMemo(
    () => [
      // Past what is answered the chart would look calm, so it says where that ends.
      ...(started?.more
        ? [
            {
              key: 'more',
              at: Date.parse(started.alerts.at(-1)!.startedAt) - 1,
              kind: 'alert' as const,
              label: 'Earlier alerts are not marked',
            },
          ]
        : []),
      ...(started?.alerts ?? [])
        .filter((a) => !matches || (a.subscription != null && matches(a.subscription)))
        .map((a): ChartMoment => ({
          key: `alert-${a.seq}`,
          at: Date.parse(a.startedAt),
          kind: 'alert',
          tone: TONES[a.severity],
          label: a.ruleName,
          open: () => void navigate({ to: `/alerts/${a.seq}` as never }),
        })),
      ...(changed?.hasNext
        ? [
            {
              key: 'more-changes',
              at: Date.parse(changed.data.at(-1)!.ts) - 1,
              kind: 'change' as const,
              label: 'Earlier changes are not marked',
            },
          ]
        : []),
      ...changeMoments(
        (changed?.data ?? [])
          .filter((c) => !subscription || c.targetName === subscription)
          .filter((c) => !matches || (c.targetName != null && matches(c.targetName))),
        !subscription,
        (id) => void navigate({ to: `/clusters/${only}/audit`, search: { event: id } } as never),
      ),
    ],
    [started, changed, subscription, matches, only, navigate],
  );
}
