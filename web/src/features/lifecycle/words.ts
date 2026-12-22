import type { DatabaseView, Job, StoreView } from './api.ts';

/** A byte figure an operator reads at a glance; an unknown one is said to be unknown. */
export function bytes(n: number | null | undefined): string {
  if (n == null) return 'unknown';
  const units = ['B', 'KB', 'MB', 'GB', 'TB'];
  let value = n;
  let unit = 0;
  while (Math.abs(value) >= 1000 && unit < units.length - 1) {
    value /= 1000;
    unit += 1;
  }
  return `${value.toLocaleString(undefined, { maximumFractionDigits: unit === 0 ? 0 : 1 })} ${units[unit]}`;
}

export function count(n: number | null | undefined): string {
  return n == null ? 'unknown' : n.toLocaleString();
}

/** `7d`, `72h`, `forever` in words: "7 days", "72 hours", "Forever". */
export function retentionWords(value: string): string {
  if (value === 'forever') return 'Forever';
  const match = /^(\d+)([dhms])$/.exec(value);
  if (!match) return value;
  const n = Number(match[1]);
  const unit = { d: 'day', h: 'hour', m: 'minute', s: 'second' }[match[2] as 'd' | 'h' | 'm' | 's'];
  return `${n.toLocaleString()} ${unit}${n === 1 ? '' : 's'}`;
}

export function quotaUnit(store: StoreView): string {
  return store.quotaUnit === 'BYTES' ? 'MiB' : 'thousand rows';
}

export function quotaWords(store: StoreView): string {
  if (store.quota === 0) return 'None';
  const used = store.quotaUsedPercent == null ? '' : ` · ${store.quotaUsedPercent}% used`;
  // The quota is set in thousands of rows; it reads in rows, as the column beside it does.
  const limit =
    store.quotaUnit === 'BYTES'
      ? `${store.quota.toLocaleString()} MiB`
      : `${(store.quota * 1000).toLocaleString()} rows`;
  return `${limit}${used}`;
}

/** `metric-packing` as an operator reads it: "Metric packing". */
export function jobName(id: string): string {
  const words = id.replaceAll(/[-.]/g, ' ');
  return words.charAt(0).toUpperCase() + words.slice(1);
}

const OUTCOMES: Record<NonNullable<Job['lastOutcome']>, string> = {
  SUCCEEDED: 'Succeeded',
  FAILED: 'Failed',
  TIMED_OUT: 'Timed out',
  LOCK_LOST: 'Lost its lock',
  INTERRUPTED: 'Interrupted',
};

export function outcomeWords(outcome: Job['lastOutcome']): string {
  return outcome ? OUTCOMES[outcome] : 'Not run yet';
}

/** Whether a job needs a look, and why, in words. */
export function jobProblem(job: Job): string | null {
  if (job.invalidSchedule) return 'Its schedule cannot be read';
  if (job.lastError) return outcomeWords(job.lastOutcome);
  return job.degraded ? 'Overdue' : null;
}

/** When the database reaches its limit at the last week's rate, in words. */
export function untilLimit(database: DatabaseView): string {
  if (database.limitBytes == null) return 'Set one in Settings, Data lifecycle';
  if (database.growthBytes == null) return 'When it is reached is known after a week';
  if (database.daysToLimit == null) return 'Not growing';
  const days = database.daysToLimit;
  if (days > 730) return 'Reached in more than two years';
  return days < 1 ? 'Reached within a day' : `Reached in about ${days.toLocaleString()} day${days === 1 ? '' : 's'}`;
}
