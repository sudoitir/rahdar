import { useMemo } from 'react';
import { ActionIcon, Button } from '@mantine/core';
import { IconX } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import a11y from '../../ui/a11y.module.css';
import type { SearchClusterEvent, SearchDoneEvent, SearchProgressEvent, SearchTailEvent } from './api.ts';
import type { StreamStatus } from './useSqlStream.ts';
import classes from './StatusLine.module.css';

const number = new Intl.NumberFormat('en-US');

/** Seconds with one decimal, in tabular figures: "4.2 s". */
export function seconds(ms: number): string {
  return `${(ms / 1000).toFixed(1)} s`;
}

type Tone = 'neutral' | 'warning' | 'danger';

interface Say {
  /** The badge's word. */
  word: string;
  tone: Tone;
  /** The sentence after the figures, when the state has one. */
  note: string | null;
}

function failedCount(clusters: readonly SearchClusterEvent[]): number {
  return clusters.filter((c) => c.state === 'FAILED').length;
}

function boundNote(done: SearchDoneEvent, shown: number): string {
  switch (done.bound) {
    case 'SCAN_CAP':
      if (shown === 0) {
        return done.matchedAtLeast > 0
          ? `Scan cap reached at ${number.format(done.matchedAtLeast)} matched. Narrow the search.`
          : 'Scan cap reached before any row matched. Narrow the search.';
      }
      return `Scan cap reached. Showing ${number.format(shown)}. More may match.`;
    case 'ROW_CAP':
      if (shown === 0) {
        return done.matchedAtLeast > 0
          ? `Row cap reached at ${number.format(done.matchedAtLeast)} matched. Narrow the search.`
          : 'Row cap reached before a row could be shown. Narrow the search.';
      }
      return `Row cap reached. Showing ${number.format(shown)}. More may match.`;
    case 'TIMEOUT':
      return `Time limit reached with ${number.format(shown)} shown`;
    case 'LIFETIME':
      return `Search lifetime reached with ${number.format(shown)} shown`;
    default:
      return '';
  }
}

/** Clusters that did not answer for a reason of their own: down, or failed while reading. */
export function downCount(clusters: readonly SearchClusterEvent[]): number {
  return clusters.filter((c) => c.state === 'FAILED' || c.cause?.code === 'UNREACHABLE').length;
}

/** Every cluster was left out, so no figure of the search says anything about any cluster. */
export function noneSearched(clusters: readonly SearchClusterEvent[]): boolean {
  return clusters.length > 0 && clusters.every((c) => c.state === 'NOT_SEARCHED' || c.state === 'NOT_SUPPORTED');
}

function say(
  status: StreamStatus,
  clusters: readonly SearchClusterEvent[],
  done: SearchDoneEvent | null,
  progress: SearchProgressEvent | null,
  shown: number,
  captured: boolean,
): Say {
  if ((status === 'complete' || status === 'partial') && noneSearched(clusters)) {
    const matchless = clusters.every((c) => c.reason === 'UNMATCHED');
    return matchless
      ? { word: 'Not matched', tone: 'neutral', note: 'FROM names nothing on the clusters in scope.' }
      : { word: 'Not searched', tone: 'warning', note: 'No cluster could be searched. The causes are in Outcome.' };
  }
  switch (status) {
    case 'idle':
      return { word: '', tone: 'neutral', note: null };
    case 'starting':
    case 'running':
      return { word: 'Running', tone: 'neutral', note: null };
    case 'tailing':
      return {
        word: 'Tailing',
        tone: 'neutral',
        note: captured
          ? 'Captured: every message routed while capture was active'
          : 'Sample: messages consumed between reads are not shown',
      };
    case 'complete':
      return {
        word: 'Complete',
        tone: 'neutral',
        note: clusters.some((c) => c.notices.some((n) => n.code === 'BROWSE_WINDOW'))
          ? 'A queue holds more than the broker returns to a browse, so it may not be fully searched. See Outcome.'
          : null,
      };
    case 'partial': {
      const failed = failedCount(clusters);
      return {
        word: 'Partial',
        tone: 'warning',
        note:
          failed > 0
            ? `${failed} of ${clusters.length} clusters failed`
            : (done?.bound && boundNote(done, shown)) || 'Some clusters answered in part',
      };
    }
    case 'stopped': {
      if (done?.bound === 'USER') {
        return {
          word: 'Stopped',
          tone: 'neutral',
          note: `You stopped it at ${seconds(progress?.elapsedMs ?? 0)}. The rows so far are kept.`,
        };
      }
      return { word: 'Stopped', tone: 'warning', note: done ? boundNote(done, shown) : null };
    }
    case 'failed':
      return { word: 'Failed', tone: 'danger', note: 'The search did not finish.' };
    case 'disconnected':
      return {
        word: 'Disconnected',
        tone: 'warning',
        note: 'The connection dropped. The search was not run again; the rows so far are kept.',
      };
  }
}

/** What a screen reader hears when the status changes, and never when only the figures do. */
function announcement(status: StreamStatus, done: SearchDoneEvent | null, failed: number): string {
  switch (status) {
    case 'starting':
    case 'running':
      return 'Search started';
    case 'tailing':
      return 'Tail started';
    case 'complete':
      return 'Search complete';
    case 'partial':
      return failed > 0 ? `Search finished with ${failed} cluster${failed === 1 ? '' : 's'} failed` : 'Search partial';
    case 'stopped':
      return done?.bound === 'USER' ? 'Search stopped' : 'Search stopped by a limit';
    case 'failed':
      return 'Search failed';
    case 'disconnected':
      return 'Connection dropped';
    default:
      return '';
  }
}

/**
 * The one line under the strip: the state in a word, then the figures, then what to do about it (design 2.5). Figures
 * are separated by spacing, not dots, and tick in tabular figures. The line itself is not a live region, because a
 * counter that changes twice a second would be read out all the time; a hidden live region says only that the search
 * started, completed, was partial or was stopped.
 */
export function StatusLine({
  status,
  clusters,
  progress,
  done,
  tail,
  shown,
  loaded = null,
  loadStep,
  captured = false,
  waiting = 0,
  filterName,
  onClearFilter,
  onRetryFailed,
  onLoadMore,
  onDetails,
}: Readonly<{
  status: StreamStatus;
  clusters: readonly SearchClusterEvent[];
  progress: SearchProgressEvent | null;
  done: SearchDoneEvent | null;
  tail: SearchTailEvent | null;
  /** Rows the grid shows, after the view filter. */
  shown: number;
  /** Rows the grid holds before the view filter, or null for a COUNT, which has no rows to compare with. */
  loaded?: number | null;
  /** How many more "Load next" fetches, from the plan's row cap. */
  loadStep: number;
  /** A tail read from capture, not from a sample. */
  captured?: boolean;
  /** Rows that arrived and wait behind the grid's pill: matched, not yet shown. */
  waiting?: number;
  /** The cluster the grid is narrowed to, when it is. */
  filterName?: string | null;
  onClearFilter: () => void;
  onRetryFailed: () => void;
  onLoadMore: () => void;
  onDetails: () => void;
}>) {
  const failed = failedCount(clusters);
  const spoken = useMemo(() => announcement(status, done, failed), [status, done, failed]);
  if (status === 'idle') return null;
  const what = say(status, clusters, done, progress, shown, captured);
  const retryable = clusters.filter((c) => c.state === 'FAILED' && c.retryable).length;
  const none = noneSearched(clusters);
  const down = downCount(clusters);
  const matched = progress ? Math.max(progress.matched, (loaded ?? 0) + waiting) : 0;
  const rate = progress && progress.elapsedMs > 0 ? Math.round((progress.matched * 1000) / progress.elapsedMs) : null;
  return (
    <div className={classes.line}>
      <div role="status" aria-live="polite" className={a11y.visuallyHidden}>
        {spoken}
      </div>
      {filterName ? (
        <span className={classes.filter}>
          Showing {filterName} only
          <ActionIcon
            variant="subtle"
            size="xs"
            aria-label={`Show every cluster, not ${filterName} only`}
            onClick={onClearFilter}
          >
            <IconX size={ICON.xs} aria-hidden />
          </ActionIcon>
        </span>
      ) : null}
      <span className={classes.state}>
        <StatusBadge tone={what.tone}>{what.word}</StatusBadge>
        {status === 'tailing' ? <span className={classes.live} aria-hidden /> : null}
      </span>
      <span className={classes.figures}>
        {progress && none ? (
          <>
            <span>Not searched</span>
            <span>{seconds(progress.elapsedMs)}</span>
          </>
        ) : null}
        {progress && !none ? (
          <>
            <span>{number.format(progress.examined)} examined</span>
            <span>
              {loaded === null || loaded === matched
                ? `${number.format(matched)} matched`
                : `${number.format(loaded)} shown of ${number.format(matched)} matched`}
            </span>
            <span>{seconds(progress.elapsedMs)}</span>
          </>
        ) : null}
        {down > 0 ? <span className={classes.down}>{`${number.format(down)} down`}</span> : null}
        {status === 'tailing' && rate !== null ? <span>{number.format(rate)} rows/s</span> : null}
        {status === 'tailing' && tail && tail.held > 0 ? (
          <span>{number.format(tail.held)} held back by the rate cap</span>
        ) : null}
      </span>
      {what.note ? <span className={classes.note}>{what.note}</span> : null}
      <span className={classes.actions}>
        {status === 'partial' && retryable > 0 ? (
          <Button size="compact-xs" variant="default" onClick={onRetryFailed}>
            Retry failed
          </Button>
        ) : null}
        {(status === 'partial' || status === 'stopped') && done?.more ? (
          <Button size="compact-xs" variant="default" onClick={onLoadMore}>
            {`Load next ${number.format(loadStep)}`}
          </Button>
        ) : null}
        <Button size="compact-xs" variant="subtle" onClick={onDetails}>
          Details
        </Button>
      </span>
    </div>
  );
}
