import { describe, expect, it } from 'vitest';

import type { MessageDetailView } from './api.ts';
import { produceDraftOf, sendDraftOf } from './resend.ts';

const message = (over: Partial<MessageDetailView> = {}): MessageDetailView => ({
  position: '146',
  type: 3,
  durable: true,
  priority: 4,
  expiration: 0,
  size: 10,
  body: '{"id":1}',
  bodyEncoding: 'TEXT',
  bodyTruncated: false,
  stringProperties: {},
  intProperties: {},
  longProperties: {},
  doubleProperties: {},
  booleanProperties: {},
  binaryProperties: [],
  redactions: [],
  withheld: [],
  tombstone: false,
  headers: [],
  ...over,
});

const masked = (location: string, path: string, clear = false) => ({
  location,
  path,
  dataClass: 'EMAIL',
  label: 'email',
  action: 'REDACT',
  clear,
});

const names = (draft: ReturnType<typeof sendDraftOf>) => draft.values.props.map((p) => p.k);

describe('a message copied into the send form', () => {
  it('keeps its body, ids and properties, and leaves nothing out', () => {
    const draft = sendDraftOf(
      message({
        correlationId: 'c-1',
        groupId: 'g-1',
        stringProperties: { region: 'eu' },
        intProperties: { attempt: 3 },
        booleanProperties: { express: true },
      }),
    );
    expect(draft.missing).toEqual([]);
    expect(draft.values).toMatchObject({ kind: 'TEXT', body: '{"id":1}', correlationId: 'c-1', groupId: 'g-1' });
    expect(draft.values.props.map(({ k, v, was }) => [k, v, was])).toEqual([
      ['region', 'eu', undefined],
      ['attempt', '3', 3],
      ['express', 'true', true],
    ]);
  });

  it.each([
    ['cut', { bodyTruncated: true }, 'body (only its start could be read)'],
    ['masked', { redactions: [masked('BODY', '$.email')] }, 'body (masked)'],
    ['withheld', { withheld: [{ location: 'BODY', reason: 'Binary.' }] }, 'body (withheld)'],
    ['a map', { type: 5 }, 'body (a map message)'],
    ['a stream', { type: 6 }, 'body (a stream message)'],
  ])('never takes a body that is %s', (_, over, words) => {
    const draft = sendDraftOf(message(over));
    expect(draft.values.body).toBe('');
    expect(draft.missing).toEqual([words]);
  });

  it('sends bytes that spell a text as bytes, and keeps the reply address', () => {
    const draft = sendDraftOf(message({ type: 4, replyTo: 'replies' }));
    expect(draft.values).toMatchObject({ kind: 'UTF8', body: '{"id":1}', replyTo: 'replies' });
    expect(draft.missing).toEqual([]);
  });

  it('takes a masked value the reader may see in clear', () => {
    const draft = sendDraftOf(message({ redactions: [masked('BODY', '$.email', true)] }));
    expect(draft.values.body).toBe('{"id":1}');
    expect(draft.missing).toEqual([]);
  });

  it('leaves out and names what is masked, cut or cannot be sent, without its value', () => {
    const draft = sendDraftOf(
      message({
        correlationId: 'ccccc, + 153 more',
        groupId: '[redacted email]',
        stringProperties: { contact: '[redacted email]', note: 'nnn, + 9 more', 'x-tenant': 'acme', digest: '/w==' },
        longProperties: { serial: 2 ** 60 },
        doubleProperties: { rate: 5, share: 0.5 },
        binaryProperties: ['digest'],
        redactions: [masked('PROPERTY', 'contact'), masked('HEADER', 'groupId')],
        priority: 9,
      }),
    );
    expect(names(draft)).toEqual(['share']);
    expect(draft.values).toMatchObject({ correlationId: '', groupId: '' });
    expect(draft.missing).toEqual([
      'correlation ID (cut short)',
      'group ID (masked)',
      'contact (masked)',
      'note (cut short)',
      'x-tenant (its name cannot be sent)',
      'digest (not text)',
      'serial (too large to copy)',
      'rate (a whole decimal number)',
      'priority 9',
    ]);
  });

  it("drops the broker's own properties, and reads from them where the message came from", () => {
    const draft = sendDraftOf(
      message({ stringProperties: { _AMQ_ORIG_QUEUE: 'orders', _AMQ_DUPL_ID: 'd-1', JMSXDeliveryCount: '10' } }),
    );
    expect(names(draft)).toEqual([]);
    expect(draft.missing).toEqual([]);
    expect(draft.origin).toBe('orders');
  });
});

describe('a record copied into the produce form', () => {
  it('opens a decoded value as JSON and drops what the dead-letter publisher wrote', () => {
    const draft = produceDraftOf(
      message({
        key: 'k-1',
        keyEncoding: 'TEXT',
        body: 'AAAA',
        bodyEncoding: 'BASE64',
        decoded: { record: { id: 1 }, serialized: '{"id":1}' },
        headers: [
          { name: 'trace', value: 't-1', encoding: 'TEXT', masked: false },
          { name: 'kafka_dlt-original-topic', value: 'orders', encoding: 'TEXT', masked: false },
          { name: 'contact', value: '[redacted email]', encoding: 'TEXT', masked: true },
        ],
      }),
    );
    expect(draft.values.key).toMatchObject({ encoding: 'TEXT', content: 'k-1' });
    expect(draft.values.value).toMatchObject({ encoding: 'REGISTRY', content: '{"id":1}' });
    expect(draft.values.headers.map((h) => h.name)).toEqual(['trace']);
    expect(draft.missing).toEqual(['contact (masked)']);
    expect(draft.origin).toBe('orders');
  });

  it('keeps a tombstone one, and never makes one of a value that could not be read', () => {
    expect(produceDraftOf(message({ tombstone: true, body: null })).values.value.encoding).toBe('NONE');
    const cut = produceDraftOf(message({ bodyTruncated: true }));
    expect(cut.values.value).toMatchObject({ encoding: 'TEXT', content: '' });
    expect(cut.missing).toEqual(['value (only its start could be read)']);
  });

  it('names the compression a value loses', () => {
    expect(produceDraftOf(message({ bodyCompression: 'gzip' })).missing).toEqual(['gzip compression']);
  });

  it('leaves out a masked key', () => {
    const draft = produceDraftOf(
      message({ key: '[redacted email]', keyEncoding: 'TEXT', redactions: [masked('HEADER', 'key')] }),
    );
    expect(draft.values.key.encoding).toBe('NONE');
    expect(draft.missing).toEqual(['key (masked)']);
  });
});
