import { ApiError, request } from '../api/request.ts';
import type { components } from '../api/schema.d.ts';
import { DENSITY_KEY, TABLE_PREFIX } from '../../ui/table/index.ts';
import { DEFAULT_VIEW_PREFIX } from '../views/defaultView.ts';

type PreferencesView = components['schemas']['PreferencesView'];
type Values = Record<string, string>;

/**
 * How the console looks for one account: its table columns, its density and the view
 * a page opens with. The server keeps them, so they are the same in
 * every browser. The browser's storage holds a copy, which is what the tables read: it is there before the first paint,
 * and it still works while the server does not answer.
 *
 * What the server has not confirmed is kept apart, per account, with its value: it outlives a closed tab, a failed
 * request and someone else signing in here.
 */
const OWNER = 'as:preferences:owner';
/** Set while the copy may hold a layout from before the server kept any. */
const TAKE_OVER = 'as:preferences:take-over';
const unsentKey = (userId: string) => `as:preferences:unsent:${userId}`;

/** What the server takes (`PreferenceService`); anything else stays in this browser. */
const SENDABLE = /^[A-Za-z0-9][A-Za-z0-9._:-]{0,199}$/;
const MAX_VALUE = 8000;
const SEND_MS = 15_000;

/** What the server refused although it looked right; asked again at the next load, not with every change. */
const refused = new Set<string>();

const belongsToAccount = (key: string) =>
  key === DENSITY_KEY || key.startsWith(TABLE_PREFIX) || key.startsWith(DEFAULT_VIEW_PREFIX);
const copiedKeys = () => Object.keys(localStorage).filter(belongsToAccount);

function readUnsent(userId: string): Values {
  try {
    const values: unknown = JSON.parse(localStorage.getItem(unsentKey(userId)) ?? '{}');
    return values && typeof values === 'object'
      ? Object.fromEntries(
          Object.entries(values).filter((entry): entry is [string, string] => typeof entry[1] === 'string'),
        )
      : {};
  } catch {
    return {};
  }
}

function writeUnsent(userId: string, values: Values): void {
  if (Object.keys(values).length > 0) localStorage.setItem(unsentKey(userId), JSON.stringify(values));
  else localStorage.removeItem(unsentKey(userId));
}

/**
 * Makes the browser's copy this account's before a table reads it, whether or not the server answers: a copy another
 * account left is dropped, and what this one changed here and never sent comes back.
 */
export function claim(userId: string): void {
  try {
    const owner = localStorage.getItem(OWNER);
    if (owner === userId) return;
    if (owner) {
      for (const key of copiedKeys()) localStorage.removeItem(key);
      localStorage.removeItem(TAKE_OVER);
    } else {
      localStorage.setItem(TAKE_OVER, '1');
    }
    localStorage.setItem(OWNER, userId);
    for (const [key, value] of Object.entries(readUnsent(userId))) localStorage.setItem(key, value);
  } catch {
    // Storage full or blocked: the tables keep their defaults for this visit.
  }
}

/** Takes the server's answer into the copy. What was changed here and is not sent yet wins over it. */
export function adopt({ userId, values }: PreferencesView): void {
  claim(userId);
  try {
    const unsent = readUnsent(userId);
    const takeOver = localStorage.getItem(TAKE_OVER) !== null;
    for (const key of copiedKeys()) {
      if (key in values || key in unsent) continue;
      // From before the server kept any, it is the account's from now on; later, it is what a tab of another account
      // left behind.
      if (takeOver) unsent[key] = localStorage.getItem(key) ?? '';
      else localStorage.removeItem(key);
    }
    writeUnsent(userId, unsent);
    localStorage.removeItem(TAKE_OVER);
    for (const [key, value] of Object.entries({ ...values, ...unsent })) {
      if (belongsToAccount(key)) localStorage.setItem(key, value);
    }
  } catch {
    // As above.
  }
}

/** Keeps a change made here until the server has it. False when the key is not the account's. */
export function keepChange(userId: string, key: string): boolean {
  if (!belongsToAccount(key)) return false;
  try {
    const value = localStorage.getItem(key);
    if (value === null) return false;
    writeUnsent(userId, { ...readUnsent(userId), [key]: value });
    return true;
  } catch {
    return false;
  }
}

/** The server refuses the request when the session is no longer this account's, as it can be in a tab left open. */
async function send(userId: string, values: Values): Promise<void> {
  // Bounded, because the next send waits for this one.
  await request<void>('/me/preferences', {
    method: 'PATCH',
    body: JSON.stringify({ userId, values }),
    signal: AbortSignal.timeout(SEND_MS),
  });
  const unsent = readUnsent(userId);
  // A key changed again meanwhile is still to be sent.
  writeUnsent(userId, Object.fromEntries(Object.entries(unsent).filter(([key, value]) => values[key] !== value)));
}

async function sendAll(userId: string): Promise<void> {
  const values = Object.fromEntries(
    Object.entries(readUnsent(userId)).filter(
      ([key, value]) => SENDABLE.test(key) && value.length <= MAX_VALUE && !refused.has(key),
    ),
  );
  if (Object.keys(values).length === 0) return;
  try {
    await send(userId, values);
  } catch (error) {
    if (!(error instanceof ApiError) || error.status !== 400) throw error;
    // One the server does not take must not hold back the others.
    for (const [key, value] of Object.entries(values)) {
      try {
        await send(userId, { [key]: value });
      } catch (one) {
        if (!(one instanceof ApiError) || one.status !== 400) throw one;
        refused.add(key);
      }
    }
  }
}

let sending: Promise<void> = Promise.resolve();

/** Sends what this account changed here, one request after another so the last change is the one that stands. */
export function sendUnsent(userId: string): Promise<void> {
  const next = sending.catch(() => {}).then(() => sendAll(userId));
  sending = next;
  return next;
}

export const readPreferences = (signal: AbortSignal) => request<PreferencesView>('/me/preferences', { signal });
