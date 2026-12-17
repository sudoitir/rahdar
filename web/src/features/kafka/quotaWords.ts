import { keyLabel, QUOTA_KEYS, type Quota, type QuotaPart } from './quotasApi.ts';

const KIBI = 1024;

/** A byte rate as a person reads it: 1048576 is "1 MiB/s". */
function byteRate(value: number): string {
  const units = ['B/s', 'KiB/s', 'MiB/s', 'GiB/s'];
  let n = value;
  let i = 0;
  while (n >= KIBI && i < units.length - 1) {
    n /= KIBI;
    i += 1;
  }
  // The same figure in every place a rate is shown: whole when it is, two decimals when it is not.
  return `${Number.isInteger(n) ? n : Number(n.toFixed(2))} ${units[i]}`;
}

/** One limit in words, with its unit: "1 MiB/s", "50 %", "Not set". */
export function limitWords(key: string, value: number | null | undefined): string {
  if (value === null || value === undefined) return 'Not set';
  if (key.endsWith('_byte_rate')) return byteRate(value);
  if (key === 'request_percentage') return `${value} %`;
  return `${value} per second`;
}

const TYPE_WORD: Record<string, string> = {
  user: 'user',
  client_id: 'client id',
  'client-id': 'client id',
  ip: 'address',
};

/** The kind of entity a part names, as a word. */
export function partKind(part: QuotaPart): string {
  const type = part.type.toLowerCase();
  return TYPE_WORD[type] ?? type;
}

/** A part with no name is the default of its kind, whether the server sends null or leaves the name out. */
const isUnnamed = (p: QuotaPart): boolean => p.name === null || p.name === undefined;

/** What a quota applies to as one short phrase: "user app", "the default for users", "user app, client id loader". */
export function entityWords(entity: QuotaPart[]): string {
  return entity.map((p) => (isUnnamed(p) ? `the default for ${partKind(p)}s` : `${partKind(p)} ${p.name}`)).join(', ');
}

/** Whether the quota is a default, which reaches entities it cannot list. */
export const isDefault = (entity: QuotaPart[]): boolean => entity.some(isUnnamed);

/** The limits a quota sets, in the order of the form, each as "Producer byte rate 1 MiB/s". */
export function limitsWords(quota: Quota): string {
  const known = QUOTA_KEYS.filter((k) => k.key in quota.limits).map((k) => k.key);
  const other = Object.keys(quota.limits).filter((k) => !known.includes(k as never));
  return [...known, ...other].map((k) => `${keyLabel(k)} ${limitWords(k, quota.limits[k])}`).join('; ');
}

/** A label that starts a cell or a sentence: "user app" reads "User app", as the review's own sentences do. */
export const capital = (label: string): string =>
  label.startsWith('ip ') ? `IP ${label.slice(3)}` : label.charAt(0).toUpperCase() + label.slice(1);

/** The units a byte rate is typed and shown in. */
export const BYTE_UNITS = [
  { unit: 'B/s', factor: 1 },
  { unit: 'KiB/s', factor: 1024 },
  { unit: 'MiB/s', factor: 1024 ** 2 },
  { unit: 'GiB/s', factor: 1024 ** 3 },
] as const;

export const isByteRate = (key: string): boolean => key.endsWith('_byte_rate');

/** The largest unit a rate reads in as a whole number or with at most two decimals: 1048576 is 1 MiB/s, 1000000 is 976.56 KiB/s. */
export function unitFor(bytes: number): (typeof BYTE_UNITS)[number]['unit'] {
  let chosen: (typeof BYTE_UNITS)[number]['unit'] = 'B/s';
  for (const u of BYTE_UNITS) if (bytes >= u.factor) chosen = u.unit;
  return chosen;
}

const factorOf = (unit: string): number => BYTE_UNITS.find((u) => u.unit === unit)?.factor ?? 1;

/** A byte rate in a unit, as a number as it is typed: no trailing zeros, at most two decimals. */
export function inUnit(bytes: number, unit: string): string {
  return String(Number((bytes / factorOf(unit)).toFixed(2)));
}

/** What an amount typed in a unit is, in bytes a second. */
export const toBytes = (amount: number, unit: string): number => Math.round(amount * factorOf(unit));

/**
 * The one unit a column of byte rates is shown in: the one the smallest rate in it reads in, so no cell reads below one.
 * Null when the column holds none.
 */
export function columnUnit(values: (number | undefined)[]): (typeof BYTE_UNITS)[number]['unit'] | null {
  const present = values.filter((v): v is number => v !== undefined && v > 0);
  return present.length === 0 ? null : unitFor(Math.min(...present));
}
