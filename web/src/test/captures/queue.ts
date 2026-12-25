import type { components } from '../../kernel/api/schema.d.ts';
import { NOW } from './data.ts';
import { QUEUED } from './screens.ts';

/** The messages waiting in one queue: a dead-letter queue, whose messages are of several kinds and sizes. */
type S = components['schemas'];

const WAITING = 137;
const PREVIEW = 200;
const KINDS = ['refund.failed', 'payout.rejected', 'refund.failed', 'card.expired', 'refund.failed'];
const REASONS = ['issuer_timeout', 'insufficient_funds', 'issuer_timeout', 'invalid_iban'];
const CARD = '[redacted card number]';
const MASKED: S['RedactionView'] = {
  location: 'BODY',
  path: '$.card',
  dataClass: 'PAN',
  label: 'card number',
  action: 'REDACT',
  clear: false,
};

const bodyOf = (i: number) =>
  JSON.stringify({
    event: KINDS[i % KINDS.length],
    reason: REASONS[(i * 3) % REASONS.length],
    amount: 1_250 + ((i * 7_919) % 48_000),
    currency: i % 4 === 0 ? 'GBP' : 'EUR',
    card: CARD,
    attempts: [1, 2, 3].slice(0, 1 + (i % 3)).map((n) => ({ n, code: `E${40 + ((i + n) % 9)}`, node: 'artemis-a1' })),
    merchant: { id: `mer-${2_000 + ((i * 37) % 700)}`, country: i % 3 === 0 ? 'NL' : 'PT' },
  });

function message(i: number): S['MessageSummaryView'] {
  const body = bodyOf(i);
  return {
    position: String(48_213_377 + i * 13),
    partition: null,
    type: 3,
    durable: i % 11 !== 3,
    priority: i % 17 === 0 ? 9 : 4,
    timestamp: NOW - (WAITING - i) * 3_300 - ((i * 577) % 900),
    expiration: 0,
    size: body.length + 214,
    groupId: null,
    correlationId: `pay-${70_110 + i * 3}`,
    bodyPreview: body.slice(0, PREVIEW),
    bodyTruncated: body.length > PREVIEW,
    propertyCount: 4,
    redactions: [MASKED],
    tombstone: false,
    key: null,
    keyEncoding: null,
    headerCount: 0,
    headers: null,
    decoded: null,
    decodedKey: null,
  };
}

const messages = Array.from({ length: WAITING }, (_, i) => message(i));

export const queued = (node: string): S['MessagePageView'] => ({
  data: messages,
  page: 1,
  pageSize: 200,
  count: WAITING,
  countUnavailable: null,
  hasNext: false,
  node,
  log: null,
  truncated: false,
  notice: null,
  filterDialect: 'selector',
  scan: null,
  bound: null,
});

/** One message read by itself, with its properties and all of its body. */
export function queuedMessage(position: string, node: string): S['MessageDetailView'] | undefined {
  const i = messages.findIndex((m) => m.position === position);
  if (i < 0) return undefined;
  return {
    ...messages[i],
    body: bodyOf(i),
    bodyTruncated: false,
    bodyEncoding: 'TEXT',
    bodyCompression: null,
    contentType: 'application/json',
    observedLimitBytes: null,
    userId: null,
    node,
    stringProperties: {
      _AMQ_ORIG_ADDRESS: 'refunds.requested',
      _AMQ_ORIG_QUEUE: 'refunds.requested',
      region: 'eu-west',
    },
    intProperties: { attempt: 1 + (i % 3) },
    longProperties: {},
    doubleProperties: {},
    booleanProperties: {},
    binaryProperties: [],
    withheld: [],
  } as S['MessageDetailView'];
}

export const QUEUE_RESOURCE = QUEUED;
