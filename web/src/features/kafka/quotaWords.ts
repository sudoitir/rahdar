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
