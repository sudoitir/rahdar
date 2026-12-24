import type {
  AnyTransferRun,
  LogState,
  LogTransferRunView,
  TransferMode,
  TransferRunView,
  TransferState,
} from './api.ts';
import type { DescriptionItem } from '../../ui/DescriptionList.tsx';
import { formatNumber, formatTenths } from '../../ui/number.ts';

export type Tone = 'warning' | 'danger' | undefined;

export const plural = (n: number, one: string, many = `${one}s`) => `${formatNumber(n)} ${n === 1 ? one : many}`;

/** Where a re-driven record's target came from, as the qualifier of "To <topic> · …". A name is only a guess. */
export const RESOLUTION_BASIS = {
  HEADER: 'from origin header',
  MAPPING: 'from your mapping',
  NAME: "from the topic's name",
} as const;

export type Resolution = keyof typeof RESOLUTION_BASIS;

/** The records a re-drive leaves out, as one row for each reason. */
export function notSent(run: LogTransferRunView): DescriptionItem[] {
  const rows: DescriptionItem[] = [];
  if (run.unresolved > 0) {
    rows.push({
      term: 'Not sent',
      value: plural(run.unresolved, 'record'),
      hint: 'Their origin topic could not be resolved, so they stay where they are',
    });
  }
  if (run.headersOnly > 0) {
    rows.push({
      term: 'Not sent · headers only',
      value: plural(run.headersOnly, 'record'),
      hint: 'They do not hold the original record, so there is nothing to send',
    });
  }
  return rows;
}

export const MODE: Record<TransferMode, { verb: string; gerund: string; past: string }> = {
  MOVE: { verb: 'Move', gerund: 'moving', past: 'moved' },
  COPY: { verb: 'Copy', gerund: 'copying', past: 'copied' },
};

/** A byte figure an operator reads at a glance; an unknown one is said to be unknown. */
export function bytes(n: number | null | undefined): string {
  if (n == null) return 'size unknown';
  const units = ['bytes', 'KB', 'MB', 'GB', 'TB'];
  let value = n;
  let unit = 0;
  while (value >= 1000 && unit < units.length - 1) {
    value /= 1000;
    unit += 1;
  }
  return unit === 0 ? plural(n, 'byte') : `${formatTenths(value)} ${units[unit]}`;
}

/** The run's state in words; colour only where something went wrong or needs the operator. */
export function stateWords(state: TransferState): { text: string; tone: Tone } {
  switch (state) {
    case 'PREVIEWED':
      return { text: 'Previewed, never started', tone: undefined };
    case 'RUNNING':
      return { text: 'Running', tone: undefined };
    case 'DONE':
      return { text: 'Done', tone: undefined };
    case 'WAITING_FOR_CAPACITY':
      return { text: 'Waiting for the target to have room', tone: 'warning' };
    case 'RETURNING':
      return { text: 'Returning held messages to the source', tone: undefined };
    case 'SUCCEEDED':
      return { text: 'Succeeded', tone: undefined };
    case 'PARTIAL':
      return { text: 'Partial: some selected messages were not transferred', tone: 'warning' };
    case 'STOPPED':
      return { text: 'Stopped', tone: 'warning' };
    case 'INTERRUPTED':
      return { text: 'Interrupted: Rahdar stopped or lost its database while it ran', tone: 'danger' };
    case 'FAILED':
      return { text: 'Failed', tone: 'danger' };
    case 'RETURNED':
      return { text: 'Returned: the held messages are back on the source', tone: undefined };
  }
}

/** A log run's state in words: a partial run left records out, because they were gone before they were read or could not be sent. */
export function logStateWords(state: LogState): { text: string; tone: Tone } {
  switch (state) {
    case 'PREVIEWED':
      return { text: 'Previewed, never started', tone: undefined };
    case 'RUNNING':
      return { text: 'Running', tone: undefined };
    case 'PARTIAL':
      return { text: 'Partial: some selected records were not copied', tone: 'warning' };
    case 'INTERRUPTED':
      return { text: 'Interrupted: a broker or Rahdar stopped while it ran', tone: 'danger' };
    case 'STOPPED':
      return { text: 'Stopped', tone: 'warning' };
    case 'DONE':
      return { text: 'Done', tone: undefined };
    case 'FAILED':
      return { text: 'Failed', tone: 'danger' };
    default:
      // A log run never ends in a relay run's states; the view's type still lists them.
      return stateWords(state);
  }
}

/** The state of a run of either engine, in words. */
export const runStateWords = (run: AnyTransferRun) =>
  run.engine === 'LOG' ? logStateWords(run.state) : stateWords(run.state);

/** What a log run is for, as the verb that names it. */
export const PURPOSE: Record<LogTransferRunView['purpose'], string> = { COPY: 'Copy', REDRIVE: 'Re-drive' };

export const ACTIVE = new Set<TransferState>(['RUNNING', 'WAITING_FOR_CAPACITY', 'RETURNING']);
export const LOG_ACTIVE = new Set<LogState>(['RUNNING']);

/** Whether this run parks messages in a staging subscription: a move between two nodes. */
export const stages = (run: TransferRunView) => run.mode === 'MOVE' && !run.sameNode;

const TONE_COLOR = { danger: 'var(--as-danger)', warning: 'var(--as-warning)' } as const;

export const toneColor = (tone: Tone) => (tone ? TONE_COLOR[tone] : undefined);
