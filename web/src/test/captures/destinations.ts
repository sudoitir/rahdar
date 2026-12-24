import { paged } from '../../kernel/api/paging.ts';
import type { components } from '../../kernel/api/schema.d.ts';
import { chain, destination, elastic, syslog, TROUBLE, webhook } from '../../features/auditexport/fixtures.ts';
import { accessFor } from '../accessSummary.ts';
import { NEVER, Refusal } from './refusal.ts';

/**
 * What the server would answer about the audit destinations, in each state their screens have, by name
 * (`&case=failing`); without one, four tools receive the trail and all are up to date.
 */
type S = components['schemas'];
type Destination = S['AuditDestinationView'];

const refuse = (status: number, slug: string, detail: string) =>
  new Refusal(status, { type: `https://rahdar.dev/problems/${slug}`, title: slug, status, detail });

const ALL = [destination(), syslog(), webhook(), elastic()];
const paused = {
  enabled: false,
  delivery: { ...TROUBLE.unreachable, failures: 0, lastError: null, nextAttemptAt: null },
};

/** The one its own page shows in this state. */
function oneIn(state: string): Destination {
  switch (state) {
    case 'failing':
    case 'waiting':
      return destination({ delivery: TROUBLE.unreachable });
    case 'nearly-lost':
      return destination({ delivery: TROUBLE.nearlyLost });
    case 'busy':
      return webhook({
        delivery: { ...TROUBLE.unreachable, lastError: 'REFUSED at entry 46903: The receiver answered 503.' },
      });
    case 'refused':
    case 'held':
      return elastic({ delivery: TROUBLE.refused });
    case 'paused':
      return webhook(paused);
    case 'late':
      return destination({
        delivery: {
          ...TROUBLE.unreachable,
          deliveredAt: '2026-12-18T14:01:58Z',
          failures: 0,
          lastError: null,
          nextAttemptAt: null,
        },
      });
    case 'new':
    case 'test-failed':
      return elastic({ createdAt: '2026-12-18T14:01:00Z', delivery: { deliveredAt: null } });
    case 'syslog':
      return syslog();
    case 'webhook':
      return webhook();
    default:
      return destination();
  }
}

/** How often the page of one was read: `not-current` answers the first time only. */
let reads = 0;

function allIn(state: string): Destination[] {
  switch (state) {
    case 'none':
    case 'older':
      return [];
    case 'one':
      return [destination()];
    case 'mixed':
      return [
        destination({ delivery: TROUBLE.nearlyLost }),
        syslog(),
        webhook(paused),
        elastic({ delivery: TROUBLE.refused }),
      ];
    case 'failing':
      return [destination({ delivery: TROUBLE.unreachable }), syslog(), webhook(), elastic()];
    case 'full':
      return Array.from({ length: 20 }, (_, i) =>
        syslog({ id: `0198c1a0-0000-7000-8000-0000000001${String(i).padStart(2, '0')}`, name: `syslog-${i + 1}` }),
      );
    default:
      return ALL;
  }
}

/** The answer in `state`, or `undefined` for what is not about the destinations. */
export function destinationsAnswer(state: string, method: string, url: URL): unknown {
  const path = url.pathname.replace('/api/v1', '');
  if (path === '/me/access' && state === 'forbidden') {
    return accessFor([
      { scopeType: 'GLOBAL', permissions: ['user:admin', 'cluster:read', 'environment:read', 'audit:read'] },
    ]);
  }
  if (method === 'POST') {
    if (path === '/audit-destinations') {
      return state === 'older'
        ? refuse(
            409,
            'audit-destination-releases-differ',
            'An older release still runs (2026.11.4 on rahdar-2) and does not know audit destinations. Finish the upgrade first.',
          )
        : oneIn('new');
    }
    if (path.endsWith('/test') && state === 'test-stale') {
      return refuse(412, 'stale-preview', 'What this changes was changed in the meantime, so nothing was changed.');
    }
    if (path.endsWith('/test')) {
      return (
        state === 'test-failed'
          ? { sent: false, reason: 'REFUSED', message: 'The receiver answered 403.' }
          : { sent: true, reason: null, message: null }
      ) satisfies S['AuditDestinationTestView'];
    }
    return undefined;
  }
  switch (path) {
    case '/audit-destinations':
      if (state === 'loading') return NEVER;
      if (state === 'error')
        return refuse(500, 'internal', 'The audit destinations could not be read from the database.');
      return paged(allIn(state));
    case '/audit-chain':
      return chain(state === 'none' || state === 'older' ? { running: false } : {});
    case '/gate/status':
      if (state !== 'held') return undefined;
      return {
        armed: true,
        providerId: 'builtin',
        attached: true,
        breakGlass: false,
        enforcing: true,
        approvers: 4,
        quorate: true,
        ungatedReplicas: 0,
        policyApprovers: null,
      } satisfies S['GateStatusView'];
    case '/operations': {
      const asked = {
        id: '0198c1a0-0000-7000-8000-0000000000d9',
        type: 'audit-destination.delete',
        summary: 'Delete audit destination splunk-security',
        state: 'HELD',
        origin: 'CONSOLE',
        username: 'marek.nowak',
        askedAt: '2026-12-18T13:12:00Z',
        held: true,
      } satisfies Partial<S['OperationView']>;
      return { data: state === 'waiting' ? [asked] : [], pageSize: 500, hasNext: false, next: null };
    }
    default:
      if (!path.startsWith('/audit-destinations/')) return undefined;
      if (state === 'loading') return NEVER;
      if (state === 'gone') return refuse(404, 'not-found', 'Audit destination not found.');
      if (path.endsWith('/resend')) {
        if (state === 'resend-nothing') {
          return refuse(409, 'audit-destination-nothing-to-resend', 'There is nothing to send again.');
        }
        return {
          firstEntry: 42_900,
          firstAt: '2026-12-15T00:00:12Z',
          entries: 5_312,
          complete: state !== 'resend-incomplete',
        } satisfies S['AuditDestinationResendView'];
      }
      if (state === 'not-current' && ++reads > 1) return refuse(503, 'unavailable', 'The database did not answer.');
      return oneIn(state);
  }
}
