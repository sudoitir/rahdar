import { useEffect, useRef, useState } from 'react';
import { Button, Text, VisuallyHidden } from '@mantine/core';
import { IconCloudOff, IconPlayerPause, IconRefresh } from '@tabler/icons-react';
import { useQueryClient } from '@tanstack/react-query';

import styles from './FreshnessBanner.module.css';
import { branding } from '../../branding.ts';

import { refreshActiveQueries, setPollingPaused } from '../api/polling.ts';
import { reconnectStreamsNow } from '../stream/sse.ts';
import { clockLabel } from '../time/time.ts';
import { useDisplayZone } from '../time/timezone.ts';
import { FRESHNESS_MARK_ID } from './FreshnessMark.tsx';
import { useFreshnessState, type FreshnessState, type OfflineCause } from './useFreshnessState.ts';
import { ICON } from '../../ui/icons.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';

/** Longer than the exit transition (`--as-duration-fast`, 120 ms), so the last words are gone only after it. */
const EXIT_MS = 400;

/** How long the stream must stay down before the banner says so: a blip that mends itself shows nothing. */
export const RECONNECT_GRACE_MS = 3_000;

export type Shown = 'offline' | 'reconnecting' | 'paused';

const ICONS = { offline: IconCloudOff, reconnecting: IconRefresh, paused: IconPlayerPause } as const;

/** The sentence a screen reader hears when the state it said last is over. */
const RECOVERED: Partial<Record<FreshnessState, string>> = {
  live: 'Data live again.',
  polling: 'Data updating on an interval.',
};

/** The bold lead of each banner, which is also what the status region announces. */
function leadOf(shown: Shown, pending: boolean): string {
  if (shown === 'offline') return 'Offline.';
  if (shown === 'reconnecting') return 'Reconnecting to the live stream.';
  return pending ? 'Paused. New data is available.' : 'Paused.';
}

/** The rest of the sentence: what is shown, since when, and why, in no more words than are true. */
function restOf(shown: Shown, at: string | null, pending: boolean, cause: OfflineCause): string {
  if (shown === 'offline') {
    const why =
      cause === 'failing'
        ? ' Every request on this page is failing.'
        : ` ${branding.productName} cannot reach the server and keeps trying.`;
    return `${at ? ` Showing data from ${at}.` : ''}${why}`;
  }
  if (shown === 'reconnecting') return at ? ` Showing data from ${at}.` : '';
  return `${at ? ` Showing data from ${at}.` : ''}${pending ? '' : ' Auto-refresh is off until you resume.'}`;
}

/**
 * Which banner is up for the state the page is in (ADR-0270). Paused and offline show at once; reconnecting only
 * after the stream has been down for `RECONNECT_GRACE_MS` without a break, so a drop that mends itself shows
 * nothing. `open` goes false when the state recovers, while `shown` keeps the last words until the exit ends.
 */
function useShown(state: FreshnessState): { shown: Shown | null; open: boolean } {
  const [view, setView] = useState<{ shown: Shown | null; open: boolean }>({ shown: null, open: false });
  useEffect(() => {
    if (state === 'paused' || state === 'offline') {
      setView({ shown: state, open: true });
      return;
    }
    if (state === 'reconnecting') {
      const timer = setTimeout(() => setView({ shown: 'reconnecting', open: true }), RECONNECT_GRACE_MS);
      return () => clearTimeout(timer);
    }
    setView((previous) => (previous.open ? { ...previous, open: false } : previous));
  }, [state]);
  // Once the exit has had time to run (the fast duration), the last words are dropped: a closed banner holds nothing.
  const { shown, open } = view;
  useEffect(() => {
    if (open || shown === null) return;
    const timer = setTimeout(() => setView({ shown: null, open: false }), EXIT_MS);
    return () => clearTimeout(timer);
  }, [open, shown]);
  return view;
}

/**
 * The words for a screen that is not current, under the header, edge to edge: Offline, Reconnecting or Paused, with
 * the action that fits (ADR-0052, ADR-0270). It never appears on a first paint that loads normally, scrolls with the
 * page (so it never covers a table's sticky header), and leaves as soon as the state recovers. It is not a live
 * region: one hidden status, always mounted here, says each transition once.
 */
export function FreshnessBanner() {
  const qc = useQueryClient();
  const { state, cause, updatedAt, pending } = useFreshnessState();
  useDisplayZone();
  const { shown, open } = useShown(state);
  const [busy, setBusy] = useState(false);
  // The cause the banner went up for is kept while it leaves, so its words do not change on the way out.
  const [shownCause, setShownCause] = useState<OfflineCause>('unreachable');
  useEffect(() => {
    if (cause) setShownCause(cause);
  }, [cause]);
  // A clock, not a full timestamp: the banner is read at a glance, and the mark's tooltip has the full time.
  const at = updatedAt ? clockLabel(updatedAt.getTime()) : null;
  const lead = shown ? leadOf(shown, pending) : null;

  // One sentence per transition: the lead when a banner comes up or changes, the recovery when it goes.
  const [message, setMessage] = useState('');
  const said = useRef<string | null>(null);
  useEffect(() => {
    const next = open ? lead : null;
    if (said.current === next) return;
    const wasOpen = said.current !== null;
    said.current = next;
    if (next !== null) setMessage(next);
    else if (wasOpen) setMessage(RECOVERED[state] ?? '');
  }, [open, lead, state]);

  const focusMark = () => document.getElementById(FRESHNESS_MARK_ID)?.focus({ preventScroll: true });

  async function retry() {
    setBusy(true);
    reconnectStreamsNow();
    try {
      await refreshActiveQueries(qc);
    } finally {
      setBusy(false);
      focusMark();
    }
  }

  return (
    <FreshnessBannerView
      shown={shown}
      open={open}
      pending={pending}
      cause={shownCause}
      at={at}
      message={message}
      busy={busy}
      onRetry={() => void retry()}
      onResume={() => {
        setPollingPaused(false);
        focusMark();
      }}
    />
  );
}

/** The banner as a pure view of what it is given, so the design-system page can show each state without a screen behind it. */
export function FreshnessBannerView({
  shown,
  open,
  pending,
  cause = 'unreachable',
  at,
  message,
  busy,
  onRetry,
  onResume,
}: Readonly<{
  shown: Shown | null;
  open: boolean;
  pending: boolean;
  /** Why the screen is offline: the server gave no answer, or every request on it fails. */
  cause?: OfflineCause;
  /** The time of the data on the screen, as a clock in the display zone, or null before anything has loaded. */
  at: string | null;
  /** What the hidden status region says now. */
  message: string;
  busy: boolean;
  onRetry: () => void;
  onResume: () => void;
}>) {
  const lead = shown ? leadOf(shown, pending) : null;
  const Icon = shown ? ICONS[shown] : null;
  return (
    <div className={styles.host} data-open={open || undefined}>
      <VisuallyHidden role="status" aria-live="polite">
        {message}
      </VisuallyHidden>
      <div className={styles.clip}>
        <div className={styles.body}>
          {shown && Icon ? (
            <div className={styles.banner} data-shown={shown} inert={!open || undefined}>
              <Icon size={ICON.lg} stroke={1.5} aria-hidden className={styles.icon} />
              <Text size="sm" component="p" className={styles.text}>
                <strong>{lead}</strong>
                {restOf(shown, at, pending, cause)}
              </Text>
              {shown === 'paused' ? (
                <Button size="xs" variant="default" onClick={onResume}>
                  Resume
                </Button>
              ) : (
                // Busy keeps its words: a spinner alone in an empty box says nothing of what is happening.
                // While it works it stays at full contrast and ignores a second press, rather than fading to the
                // disabled colour that would make its words hard to read.
                <Button
                  size="xs"
                  variant="default"
                  aria-disabled={busy || undefined}
                  aria-busy={busy || undefined}
                  leftSection={busy ? <LoadingState variant="inline" label="Retrying" /> : undefined}
                  onClick={() => {
                    if (!busy) onRetry();
                  }}
                >
                  Retry now
                </Button>
              )}
            </div>
          ) : null}
        </div>
      </div>
    </div>
  );
}
