import type { Chain, Check } from './api.ts';
import type { Destination } from './destinationsApi.ts';

export const HEAD_HASH = '9f3c1b7e52d84a06c1e7f0b39a5d2c48e6f1702b8d9c35a4e07b61f2c8d3a95e';

export const chain = (over: Partial<Chain> = {}): Chain => ({
  running: true,
  switchedAt: '2026-08-04T08:20:00Z',
  switchedBy: 'nadia.rahimi',
  headEntry: 48_211,
  headHash: HEAD_HASH,
  firstEntry: 12_031,
  purgedAt: '2026-12-18T03:30:00Z',
  waitingSince: null,
  failures: 0,
  ...over,
});

const checkId = (n: number) => `0198c1a0-0000-7000-8000-00000000e1${String(n).padStart(2, '0')}`;

/** Entries and records of a check, changed one by one. */
interface Parts {
  entries?: Partial<Check['entries']>;
  records?: Partial<Check['records']>;
  heads?: Partial<Check['heads']>;
}

/** The check number `n`, by default one that verified all that retention left. */
export const check = (
  n: number,
  { entries, records, heads, ...over }: Omit<Partial<Check>, keyof Parts> & Parts = {},
): Check => ({
  id: checkId(n),
  status: 'VERIFIED_WITHIN_RETENTION',
  requestedBy: 'jonas.weber',
  requestedAt: '2026-12-18T09:02:00Z',
  finishedAt: '2026-12-18T09:03:41Z',
  entries: {
    checked: 36_071,
    from: 12_031,
    to: 48_101,
    head: 48_101,
    removedByRetention: 12_030,
    gaps: 0,
    lostRecords: 0,
    gapsWithoutCount: 0,
    ...entries,
  },
  records: {
    complete: true,
    checked: 35_904,
    from: '2026-09-19T14:07:22Z',
    to: '2026-12-18T09:01:58Z',
    removedByRetention: 0,
    withoutEntry: 0,
    later: 2,
    notChained: 0,
    notProvable: 0,
    ...records,
  },
  heads: { given: 0, matched: 0, tooOld: 0, ...heads },
  findings: 0,
  finding: null,
  ...over,
});

export const running = (over: Parameters<typeof check>[1] = {}): Check =>
  check(90, {
    status: 'RUNNING',
    requestedAt: '2026-12-18T14:06:30Z',
    finishedAt: null,
    requestedBy: 'amira.haddad',
    ...over,
    entries: { checked: 14_500, to: 26_530, head: 48_211, ...over.entries },
    records: { complete: false, checked: 0, from: null, to: null, later: 0, ...over.records },
  });

export const whole = () =>
  check(1, {
    status: 'VERIFIED',
    entries: { checked: 36_071, from: 1, to: 36_071, head: 36_071, removedByRetention: 0 },
    records: { from: '2026-10-05T07:12:00Z' },
    heads: { given: 1, matched: 1 },
  });

export const incomplete = () =>
  check(1, {
    status: 'INCOMPLETE',
    entries: { gaps: 2, lostRecords: 214, gapsWithoutCount: 1 },
    records: { notChained: 38, notProvable: 1 },
    heads: { given: 2, matched: 1, tooOld: 1 },
  });

export const broken = (over: Partial<Check> = {}) =>
  check(1, {
    status: 'BROKEN',
    findings: 3,
    finding: {
      code: 'RECORD_DELETED',
      entry: 31_477,
      auditEventId: 90_412,
      text: 'Audit record 90412 of entry 31477 was deleted, and retention did not do it.',
    },
    ...over,
  });

/** When the record of an entry was written: they are spread evenly from the first of them to the last. */
export function entryTime(entry: number, first = 12_031, last = 48_211): string {
  const [from, to] = [first === 1 ? '2026-10-05T07:12:00Z' : '2026-09-19T14:07:22Z', '2026-12-18T14:05:12Z'].map((at) =>
    Date.parse(at),
  );
  return new Date(from + ((to - from) * (entry - first)) / Math.max(1, last - first)).toISOString();
}

export const DESTINATION_ID = '0198c1a0-0000-7000-8000-0000000000f1';
const otherId = (n: number) => `0198c1a0-0000-7000-8000-0000000000f${n}`;

/** A destination, changed part by part; by default Splunk, up to date. */
export const destination = ({
  settings,
  delivery,
  ...over
}: Omit<Partial<Destination>, 'settings' | 'delivery'> & {
  settings?: Destination['settings'];
  delivery?: Partial<Destination['delivery']>;
} = {}): Destination => ({
  id: DESTINATION_ID,
  name: 'splunk-security',
  kind: 'SPLUNK_HEC',
  enabled: true,
  settings: settings ?? { url: 'https://splunk.example.com:8088', sourceType: 'rahdar:audit' },
  hasPath: false,
  secretsSet: ['token'],
  createdAt: '2026-10-05T07:12:00Z',
  updatedAt: '2026-10-05T07:12:00Z',
  delivery: {
    confirmed: true,
    deliveredEntry: 48_211,
    waitingEntries: 0,
    waitingSince: null,
    keptUntil: null,
    deliveredAt: '2026-12-18T14:01:12Z',
    failures: 0,
    lastError: null,
    nextAttemptAt: null,
    refusedEntry: null,
    ...delivery,
  },
  ...over,
});

export const syslog = (over: Parameters<typeof destination>[0] = {}): Destination =>
  destination({
    id: otherId(2),
    name: 'syslog-archive',
    kind: 'SYSLOG',
    settings: { host: 'syslog.example.com', port: 6514 },
    secretsSet: [],
    ...over,
    delivery: { confirmed: false, ...over.delivery },
  });

export const webhook = (over: Parameters<typeof destination>[0] = {}): Destination =>
  destination({
    id: otherId(3),
    name: 'soc-webhook',
    kind: 'WEBHOOK',
    settings: { url: 'https://hooks.example.com' },
    hasPath: true,
    secretsSet: ['signingKey'],
    ...over,
  });

export const elastic = (over: Parameters<typeof destination>[0] = {}): Destination =>
  destination({
    id: otherId(4),
    name: 'elastic-audit',
    kind: 'ELASTIC',
    settings: { url: 'https://elastic.example.com:9200', index: 'audit-trail' },
    secretsSet: ['apiKey'],
    ...over,
  });

/** What a destination that does not get on says, by why: how long it waits and when its first record is lost. */
export const TROUBLE = {
  unreachable: {
    deliveredEntry: 46_902,
    waitingEntries: 1_309,
    waitingSince: '2026-12-16T21:40:00Z',
    keptUntil: '2027-03-16T21:40:00Z',
    deliveredAt: '2026-12-16T21:39:48Z',
    failures: 214,
    lastError: 'CONNECTION entries 46903 to 47102: The receiver could not be reached, or the connection broke.',
    nextAttemptAt: '2026-12-18T14:11:00Z',
  },
  refused: {
    deliveredEntry: 47_880,
    waitingEntries: 331,
    waitingSince: '2026-12-17T19:05:00Z',
    keptUntil: '2027-03-17T19:05:00Z',
    deliveredAt: '2026-12-17T19:04:51Z',
    failures: 97,
    lastError: 'REFUSED entry 47881: An entry was refused with status 400.',
    nextAttemptAt: '2026-12-18T14:11:00Z',
    refusedEntry: 47_881,
  },
  nearlyLost: {
    deliveredEntry: 21_377,
    waitingEntries: 26_834,
    waitingSince: '2026-09-25T08:10:00Z',
    keptUntil: '2026-12-24T08:10:00Z',
    deliveredAt: '2026-09-25T08:09:40Z',
    failures: 4_120,
    lastError: 'REFUSED at entry 21378: The receiver answered 401.',
    nextAttemptAt: '2026-12-18T14:11:00Z',
  },
} satisfies Record<string, Partial<Destination['delivery']>>;
