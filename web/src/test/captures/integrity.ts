import type { components } from '../../kernel/api/schema.d.ts';
import {
  broken,
  chain,
  check,
  entryTime,
  HEAD_HASH,
  incomplete,
  running,
  whole,
} from '../../features/auditexport/fixtures.ts';
import type { Chain, Check } from '../../features/auditexport/api.ts';
import { plan } from '../../features/approvals/fixtures.ts';
import { hold, holdPage, retention } from '../../features/auditfeed/fixtures.ts';
import { accessFor } from '../accessSummary.ts';
import { NEVER, Refusal } from './refusal.ts';

/**
 * What the server would answer about the audit chain, in each state its screen has, by name (`&case=broken`); without
 * one, the trail was checked this morning and holds as far as retention reaches.
 */
type S = components['schemas'];

const refuse = (status: number, detail: string) =>
  new Refusal(status, { type: 'https://rahdar.dev/problems/internal', title: 'internal', status, detail });

const EARLIER = [
  check(11, { requestedAt: '2026-12-11T09:00:00Z', entries: { from: 9_800, to: 45_020, head: 45_020 } }),
  check(12, {
    status: 'CANCELLED',
    requestedBy: 'amira.haddad',
    requestedAt: '2026-12-10T16:40:00Z',
    entries: { from: 9_790, to: 20_100 },
  }),
  check(13, {
    status: 'INCOMPLETE',
    requestedAt: '2026-12-04T09:00:00Z',
    entries: { from: 7_300, to: 41_870, head: 41_870 },
    records: { notChained: 12 },
  }),
  check(14, { requestedAt: '2026-11-27T09:00:00Z', entries: { from: 5_100, to: 38_660, head: 38_660 } }),
];

function chainIn(state: string): Chain {
  switch (state) {
    case 'never':
      return chain({
        running: false,
        switchedAt: null,
        switchedBy: null,
        headEntry: 0,
        headHash: '0'.repeat(64),
        firstEntry: 1,
        purgedAt: null,
      });
    case 'started':
      return chain({ headEntry: 0, headHash: '0'.repeat(64), firstEntry: 1, purgedAt: null });
    case 'off':
      return chain({ running: false, switchedAt: '2026-12-18T10:30:00Z', switchedBy: 'marek.nowak' });
    case 'behind':
      return chain({ waitingSince: '2026-12-18T12:20:00Z' });
    case 'failing':
      return chain({ waitingSince: '2026-12-17T22:14:00Z', failures: 41 });
    case 'verified':
      return chain({ firstEntry: 1, headEntry: 36_180, purgedAt: null, switchedAt: '2026-10-05T07:12:00Z' });
    default:
      return chain();
  }
}

function checksIn(state: string): Check[] {
  switch (state) {
    case 'never':
    case 'started':
    case 'unchecked':
      return [];
    case 'first':
      return [running()];
    case 'verified':
      return [whole()];
    case 'incomplete':
      return [incomplete(), ...EARLIER];
    case 'broken':
      return [broken(), ...EARLIER];
    case 'cut':
      return [
        broken({
          findings: 1,
          finding: { code: 'ENTRY_MISSING', entry: 40_212, auditEventId: null, text: 'Entry 40212 is missing.' },
          entries: { ...check(1).entries, checked: 28_181, to: 40_211 },
          records: { ...check(1).records, complete: false, checked: 0, from: null, to: null, later: 0 },
        }),
        ...EARLIER,
      ];
    case 'rewritten':
      return [
        broken({
          findings: 1,
          finding: {
            code: 'HEAD_DIFFERS',
            entry: 45_020,
            auditEventId: null,
            text: 'Entry 45020 does not have the hash of the head that was given.',
          },
          heads: { given: 1, matched: 0, tooOld: 0 },
        }),
        ...EARLIER,
      ];
    case 'earlier':
      return [check(1), broken({ id: check(9).id, requestedAt: '2026-12-15T11:00:00Z' }), ...EARLIER];
    case 'running':
      return [running(), check(1), ...EARLIER];
    case 'comparing':
      return [
        running({ entries: { checked: 36_181, to: 48_211 }, records: { checked: 21_500 } }),
        check(1),
        ...EARLIER,
      ];
    case 'unfinished':
      return [check(8, { status: 'FAILED', requestedAt: '2026-12-18T13:00:00Z' }), check(1), ...EARLIER];
    default:
      return [check(1, state === 'compared' ? { heads: { given: 1, matched: 1 } } : {}), ...EARLIER];
  }
}

/** The answer in `state`, or `undefined` for what is not about the chain. */
export function integrityAnswer(state: string, method: string, url: URL): unknown {
  const path = url.pathname.replace('/api/v1', '');
  if (path === '/me/access' && (state === 'forbidden' || state === 'auditor')) {
    const more = state === 'auditor' ? ['audit:chain'] : [];
    return accessFor([
      { scopeType: 'GLOBAL', permissions: ['user:admin', 'cluster:read', 'environment:read', 'audit:read', ...more] },
    ]);
  }
  if (method === 'POST') {
    if (path === '/operations/types/audit-chain.stop/preview') {
      return plan({ type: 'audit-chain.stop', outcome: state === 'held' ? 'HOLD' : 'RUN' });
    }
    return undefined;
  }
  const standing = chainIn(state);
  switch (path) {
    case '/audit-chain':
      if (state === 'loading') return NEVER;
      if (state === 'error') return refuse(500, 'The audit chain could not be read from the database.');
      return standing;
    case '/audit-chain/verifications':
      return { data: checksIn(state), pageSize: 100, hasNext: false, next: null };
    case '/audit-chain/entries': {
      const entry = Number(url.searchParams.get('cursor')) - 1;
      const at = entryTime(entry, standing.firstEntry, standing.headEntry);
      const data = [{ entry, kind: 'EVENT', auditEventId: entry, at, hash: HEAD_HASH, previousHash: HEAD_HASH }];
      return { data, pageSize: 1, hasNext: false, next: null };
    }
    case '/operations': {
      if (!url.searchParams.has('type')) return undefined;
      const asked = {
        id: '0198c1a0-0000-7000-8000-0000000000d8',
        type: 'audit-chain.stop',
        summary: 'Turn the audit chain off',
        state: 'HELD',
        origin: 'CONSOLE',
        username: 'marek.nowak',
        askedAt: '2026-12-18T13:12:00Z',
        held: true,
      } satisfies Partial<S['OperationView']>;
      return { data: state === 'waiting' ? [asked] : [], pageSize: 1, hasNext: false, next: null };
    }
    case '/audit-hand-overs': {
      const kept = { pluginId: 'acme-trail', startedAt: null, doneAt: null, outlook: null };
      const data = (state === 'kept' ? [kept] : []) satisfies S['AuditHandOverView'][];
      return { data, page: 1, pageSize: 50, count: data.length, hasNext: false };
    }
    case '/legal-holds':
      return holdPage([
        hold(),
        hold({ id: '0198c1a0-0000-7000-8000-0000000000c2', records: { from: '2026-12-10T00:00:00Z' } }),
      ]);
    case '/legal-holds/retention':
      return state === 'forever' ? retention({ retention: 'forever', cutoff: null }) : retention();
    default:
      return undefined;
  }
}
