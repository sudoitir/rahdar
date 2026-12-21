import type { Operation, OperationState, OperationStep } from './api.ts';

type Tone = 'neutral' | 'info' | 'warning' | 'danger';

/** Where an operation stands. Colour enters only where something went wrong or is not known. */
export const STATE: Readonly<Record<OperationState, { word: string; tone: Tone }>> = {
  HELD: { word: 'Waiting for approval', tone: 'info' },
  APPROVED: { word: 'Approved', tone: 'neutral' },
  REJECTED: { word: 'Rejected', tone: 'neutral' },
  CANCELLED: { word: 'Cancelled', tone: 'neutral' },
  EXPIRED: { word: 'Expired', tone: 'neutral' },
  RUNNING: { word: 'Running', tone: 'neutral' },
  SUCCEEDED: { word: 'Done', tone: 'neutral' },
  PARTIAL: { word: 'Partly done', tone: 'warning' },
  FAILED: { word: 'Failed', tone: 'danger' },
  REFUSED: { word: 'Refused', tone: 'danger' },
  OUTCOME_UNKNOWN: { word: 'Outcome unknown', tone: 'warning' },
};

/** How one step ended. */
export const OUTCOME: Readonly<Record<OperationStep['outcome'], { word: string; tone: Tone }>> = {
  PENDING: { word: 'Running', tone: 'neutral' },
  SUCCESS: { word: 'Done', tone: 'neutral' },
  FAILURE: { word: 'Failed', tone: 'danger' },
  REFUSED: { word: 'Refused', tone: 'danger' },
  IN_DOUBT: { word: 'Not confirmed', tone: 'warning' },
};

/** Who made it: a person, or Rahdar when nobody was signed in. */
export const who = (operation: Operation, product: string) => operation.username ?? product;

/** Where it was asked for, naming the API token when one was used. */
export function whereFrom({ origin, tokenName }: Pick<Operation, 'origin' | 'tokenName'>): string {
  switch (origin) {
    case 'CONSOLE':
      return 'Console';
    case 'AGENT':
      return tokenName ? `Assistant, with token ${tokenName}` : 'Assistant';
    case 'API':
      return tokenName ? `API, with token ${tokenName}` : 'API';
    case 'SYSTEM':
      return 'Automatic';
  }
}

/** An audit action as words: `RESET_GROUP_OFFSETS` reads "Reset group offsets". */
export function actionWords(action: string): string {
  const words = action
    .toLowerCase()
    .replaceAll(/[_.-]+/g, ' ')
    .trim();
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** How long it took: `0.4 s`, `12 s`, `3m 05s`, `2h 10m`. */
export function tookLabel(from: string, to: string): string {
  const ms = Math.max(0, Date.parse(to) - Date.parse(from));
  if (ms < 10_000) return `${(ms / 1000).toFixed(1)} s`;
  const seconds = Math.round(ms / 1000);
  if (seconds < 60) return `${seconds} s`;
  const pad = (n: number) => String(n).padStart(2, '0');
  if (seconds < 3600) return `${Math.floor(seconds / 60)}m ${pad(seconds % 60)}s`;
  return `${Math.floor(seconds / 3600)}h ${pad(Math.floor((seconds % 3600) / 60))}m`;
}
