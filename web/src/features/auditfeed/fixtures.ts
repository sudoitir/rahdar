import type { AuditRetention, Hold, HoldPage, PendingRelease, ReleasePreview } from './api.ts';

export const HOLD_ID = '0198c1a0-0000-7000-8000-0000000000c1';
export const RELEASE_REQUEST = '0198c1a0-0000-7000-8000-0000000000d7';

export const hold = (over: Partial<Hold> = {}): Hold => ({
  id: HOLD_ID,
  active: true,
  reason: 'Payment dispute with a customer, case 2026-114',
  records: { from: '2026-06-01T00:00:00Z', to: '2026-08-31T23:59:59.999999Z', username: 'jonas.weber' },
  clusterName: null,
  placedBy: 'nadia.rahimi',
  placedAt: '2026-10-02T09:14:00Z',
  releasedBy: null,
  releasedAt: null,
  releaseReason: null,
  ...over,
});

export const released = (over: Partial<Hold> = {}): Hold =>
  hold({
    active: false,
    releasedBy: 'nadia.rahimi',
    releasedAt: '2026-11-20T10:30:00Z',
    releaseReason: 'The case is closed.',
    ...over,
  });

export const holdPage = (data: Hold[], over: Partial<HoldPage> = {}): HoldPage => ({
  data,
  pageSize: 500,
  hasNext: false,
  next: null,
  active: data.filter(({ active }) => active).length,
  maxActive: 200,
  instancesWithoutHolds: 0,
  ...over,
});

export const retention = (over: Partial<AuditRetention> = {}): AuditRetention => ({
  retention: '90d',
  cutoff: '2026-09-19T14:07:20Z',
  nextPurgeAt: '2026-12-19T03:30:00Z',
  lastPurgeAt: '2026-12-18T03:30:00Z',
  lastPurgeError: null,
  ...over,
});

export const frees = (over: Partial<ReleasePreview> = {}): ReleasePreview => ({
  retention: retention(),
  months: [
    { month: '2026-06', due: 4180, undelivered: 0, later: 0, kept: 0 },
    { month: '2026-07', due: 5102, undelivered: 0, later: 0, kept: 312 },
    { month: '2026-08', due: 3198, undelivered: 0, later: 0, kept: 0 },
  ],
  atLeast: false,
  purgeRefused: null,
  ...over,
});

export const pendingRelease = (over: Partial<PendingRelease> = {}): PendingRelease => ({
  requestId: RELEASE_REQUEST,
  holdId: HOLD_ID,
  requestedBy: 'jonas.weber',
  requestedAt: '2026-12-18T12:51:00Z',
  expiresAt: '2026-12-19T12:51:00Z',
  ...over,
});
