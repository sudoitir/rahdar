import { useEffect, useRef } from 'react';
import { ActionIcon, Group, Text, Tooltip } from '@mantine/core';
import { IconPlayerPause, IconPlayerPlay } from '@tabler/icons-react';
import { useQueryClient } from '@tanstack/react-query';

import styles from './FreshnessMark.module.css';
import { branding } from '../../branding.ts';

import { refreshActiveQueries, setPollingPaused, usePollingPaused } from '../api/polling.ts';
import { absoluteLabel, elapsedLabel, useServerNow } from '../time/time.ts';
import { useDisplayZone } from '../time/timezone.ts';
import { useFreshnessState, type FreshnessState, type OfflineCause } from './useFreshnessState.ts';
import { ICON } from '../../ui/icons.ts';

/** The mark's id: where focus goes when the banner's action is done and the banner may have left. */
export const FRESHNESS_MARK_ID = 'as-freshness-mark';

const WORDS: Record<FreshnessState, string> = {
  live: 'Live',
  polling: 'Polling',
  reconnecting: 'Reconnecting',
  offline: 'Offline',
  paused: 'Paused',
};

/**
 * The everyday words: the cell is as wide as the widest of them, so going between Live, Polling, Paused and Offline
 * moves nothing. Reconnecting is not reserved: holding its width on every screen left a hole in the header that said
 * nothing, and while it shows it widens the status zone leftwards only, into the space before it, never into the
 * search or the place (the header's grid holds those).
 */
const EVERY_WORD = [WORDS.live, WORDS.polling, WORDS.paused, WORDS.offline];

const LEAD: Record<Exclude<FreshnessState, 'offline' | 'paused'>, string> = {
  live: 'Updates arrive over the live stream.',
  polling: 'Refreshed on an interval; no live stream on this page.',
  reconnecting: 'Reconnecting to the live stream.',
};

/**
 * What the tooltip says, mounted only while it is open: the one place the age of the data is counted, so the clock
 * ticks (once a second) only while someone reads it and the header itself never changes.
 */
function MarkTip({
  state,
  cause,
  failing,
  updatedAt,
  pending,
  observed,
}: Readonly<{
  state: FreshnessState;
  cause: OfflineCause | null;
  failing: number;
  updatedAt: Date | null;
  pending: boolean;
  observed: number;
}>) {
  const now = useServerNow();
  useDisplayZone();
  const at = updatedAt ? absoluteLabel(updatedAt.getTime()) : null;
  if (state === 'offline') {
    const why =
      cause === 'failing'
        ? 'Every request on this page is failing.'
        : `${branding.productName} cannot reach the server.`;
    return (
      <>
        {why}
        {at ? ` Showing data from ${at}.` : ''}
      </>
    );
  }
  let lead: string = state === 'paused' ? 'Auto-refresh is paused.' : LEAD[state];
  if (state === 'paused' && pending) lead += ' New data is available.';
  let detail = 'Nothing on this page has loaded yet.';
  if (observed > 0 && updatedAt && at) detail = `Last update at ${at} (${elapsedLabel(now - updatedAt.getTime())} ago)`;
  // A view whose own request failed says why where it is; the mark only says that part of the page is not current.
  const part = failing > 0 ? 'Part of this page could not load; it says why where it failed.' : null;
  return (
    <>
      {lead}
      <br />
      {detail}
      {part ? (
        <>
          <br />
          {part}
        </>
      ) : null}
    </>
  );
}

/**
 * The header's answer to "is this current?" (ADR-0052, ADR-0270): a dot and one word, silent when everything is
 * well, with the pause control beside it. No ticking text: the age of the data, and the time of the last update,
 * are in a tooltip that opens by hover or by focus, and a banner under the header says in words when it is not
 * current (`FreshnessBanner`).
 */
export function FreshnessMark() {
  const qc = useQueryClient();
  const freshness = useFreshnessState();
  const paused = usePollingPaused();

  // Resuming refetches the screen: the intervals pick up again on their own (ADR-0118), but the first thing an
  // operator needs after unpausing is current data, not data up to one interval old. It is here, on the one mark,
  // so the banner's Resume and the pause control run it once.
  const wasPaused = useRef(paused);
  useEffect(() => {
    const resumed = wasPaused.current && !paused;
    wasPaused.current = paused;
    if (resumed) void refreshActiveQueries(qc);
  }, [paused, qc]);

  return <FreshnessMarkView {...freshness} paused={paused} onTogglePause={() => setPollingPaused(!paused)} />;
}

/** The mark as a pure view of what it is given, so the design-system page can show every state without a screen behind it. */
export function FreshnessMarkView({
  state,
  cause = null,
  failing = 0,
  updatedAt,
  pending,
  observed,
  paused,
  onTogglePause,
}: Readonly<{
  state: FreshnessState;
  /** Why the screen is offline, which the tooltip says; null when it is not. */
  cause?: OfflineCause | null;
  /** How many of the screen's requests failed while the rest are current. */
  failing?: number;
  updatedAt: Date | null;
  pending: boolean;
  observed: number;
  paused: boolean;
  onTogglePause: () => void;
}>) {
  return (
    <Group gap="xs" wrap="nowrap" className={styles.mark}>
      <Tooltip
        label={
          <MarkTip
            state={state}
            cause={cause}
            failing={failing}
            updatedAt={updatedAt}
            pending={pending}
            observed={observed}
          />
        }
        position="bottom-end"
        events={{ hover: true, focus: true, touch: false }}
        multiline
        classNames={{ tooltip: styles.tip }}
      >
        <span
          id={FRESHNESS_MARK_ID}
          className={styles.status}
          tabIndex={0}
          role="group"
          aria-label={`Data ${WORDS[state].toLowerCase()}`}
        >
          <Text component="span" size="xs" c="dimmed" className={styles.state} data-state={state}>
            <span className={styles.face}>
              <span className={styles.dot} data-state={state} aria-hidden="true" />
              {WORDS[state]}
            </span>
            {/* The everyday words, with the dot's room, drawn invisibly in the same cell from an attribute (so they
                are not text a reader or a search finds): the cell is as wide as the widest in the font as rendered,
                and the dot and word sit at its end, against the pause control, with a short word's spare room before
                it rather than between it and its control. */}
            {EVERY_WORD.map((word) => (
              <span key={word} className={styles.reserve} data-word={word} aria-hidden="true" />
            ))}
          </Text>
        </span>
      </Tooltip>
      {/* Paused is carried three ways, none of them colour alone: the pressed fill and edge here, `aria-pressed`,
          and the word beside it. The edge is the accent, not a warning: paused is not an error. */}
      <Tooltip label={paused ? 'Resume auto-refresh' : 'Pause auto-refresh'} position="bottom">
        <ActionIcon
          variant="subtle"
          className={paused ? `${styles.iconButton} ${styles.pressed}` : styles.iconButton}
          aria-label={paused ? 'Resume auto-refresh' : 'Pause auto-refresh'}
          aria-pressed={paused}
          onClick={onTogglePause}
        >
          {paused ? (
            <IconPlayerPlay size={ICON.lg} stroke={1.5} aria-hidden />
          ) : (
            <IconPlayerPause size={ICON.lg} stroke={1.5} aria-hidden />
          )}
        </ActionIcon>
      </Tooltip>
    </Group>
  );
}
