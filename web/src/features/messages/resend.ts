import { randomId } from '@mantine/hooks';

import type { MessageDetailView } from './api.ts';
import type { ProduceForm, SideState } from './ProduceRecord.tsx';
import type { SendForm } from './SendMessage.tsx';

/** A form filled from a message, with what of the message it could not be filled with. */
export interface Draft<Form> {
  values: Form;
  /** What was left out, each with its reason, such as "customer (masked)". Never a value. */
  missing: string[];
  /** Where the message was before it was dead-lettered, when the message says so. */
  origin?: string;
}

/** The mark a broker's management listing leaves where it cut a value. */
const CUT = /, \+ \d+ more$/;
/** Set by a broker or its client, and set again on the new message. A copied duplicate id would make it a duplicate. */
const BROKERS_OWN = /^(_AMQ_|__AMQ|AMQ_|JMS|x-death$|x-first-death-|x-last-death-|x-delivery-count$)/;
/** What a dead-letter publisher writes about the failure, and writes anew when the record fails again. */
const FAILURE_HEADER = /^(kafka_dlt-|__connect\.errors\.|openbroker\.)/;
/** Where a queue's dead letter came from, by the name its broker gives the property. */
const ORIGINS = ['_AMQ_ORIG_QUEUE', '_AMQ_ORIG_ADDRESS', 'x-first-death-queue'];
const ORIGIN_TOPICS = ['openbroker.origin.topic', 'kafka_dlt-original-topic', '__connect.errors.topic'];
/** The names a sent property may have: a Java identifier that is not a word of the selector language. */
const PROPERTY_NAME = /^[\p{L}_$][\p{L}\p{N}_$]*$/u;
const SELECTOR_WORD = /^(null|true|false|not|and|or|between|like|in|is|escape)$/i;
/** The message types whose body is neither a text nor bytes, so a send cannot make one. */
const STRUCTURED: Record<number, string> = { 2: 'an object message', 5: 'a map message', 6: 'a stream message' };
/** A message sent as bytes, whatever they spell. */
const BYTES = 4;

type Location = 'HEADER' | 'PROPERTY' | 'BODY';

const maskedAt = (m: MessageDetailView, location: Location, path?: string): boolean =>
  m.redactions.some((r) => !r.clear && r.location === location && (path === undefined || r.path === path));

/** Why a body cannot be sent again as it was read, or nothing when it can. */
function bodyFault(m: MessageDetailView): string | undefined {
  if (m.withheld.some((w) => w.location === 'BODY')) return 'withheld';
  if (maskedAt(m, 'BODY')) return 'masked';
  if (m.bodyTruncated) return 'only its start could be read';
  return m.type == null ? undefined : STRUCTURED[m.type];
}

/** A header that can be sent again; one that cannot is named in `missing`. */
function headerOf(
  m: MessageDetailView,
  field: 'correlationId' | 'groupId' | 'replyTo',
  label: string,
  missing: string[],
): string {
  const value = m[field];
  if (!value) return '';
  const fault = maskedAt(m, 'HEADER', field) ? 'masked' : CUT.test(value) ? 'cut short' : undefined;
  if (!fault) return value;
  missing.push(`${label} (${fault})`);
  return '';
}

/** Why a property cannot be sent again, or nothing when it can. */
function propertyFault(m: MessageDetailView, name: string, value: string | number | boolean): string | undefined {
  if (maskedAt(m, 'PROPERTY', name)) return 'masked';
  if (m.binaryProperties?.includes(name)) return 'not text';
  if (typeof value === 'string' && CUT.test(value)) return 'cut short';
  if (!PROPERTY_NAME.test(name) || SELECTOR_WORD.test(name)) return 'its name cannot be sent';
  // JSON has one number type, so 5.0 would arrive as the integer 5 and a consumer reading a double would fail.
  if (name in m.doubleProperties && Number.isInteger(value)) return 'a whole decimal number';
  // A browser holds a whole number exactly only up to 2^53.
  if (typeof value === 'number' && Number.isInteger(value) && !Number.isSafeInteger(value)) return 'too large to copy';
  return undefined;
}

/**
 * The send form of a queue's message. What was masked, withheld or cut is left out and named: sent back as it was read,
 * it would replace the real value with its stand-in.
 */
export function sendDraftOf(m: MessageDetailView): Draft<SendForm> {
  const missing: string[] = [];
  const fault = bodyFault(m);
  if (fault) missing.push(`body (${fault})`);
  const correlationId = headerOf(m, 'correlationId', 'correlation ID', missing);
  const groupId = headerOf(m, 'groupId', 'group ID', missing);
  const replyTo = headerOf(m, 'replyTo', 'reply address', missing);

  const props: SendForm['props'] = [];
  const typed = {
    ...m.stringProperties,
    ...m.intProperties,
    ...m.longProperties,
    ...m.doubleProperties,
    ...m.booleanProperties,
  };
  for (const [name, value] of Object.entries(typed)) {
    if (BROKERS_OWN.test(name)) continue;
    const wrong = propertyFault(m, name, value);
    if (wrong) missing.push(`${name} (${wrong})`);
    else
      props.push({ id: randomId(), k: name, v: String(value), ...(typeof value === 'string' ? {} : { was: value }) });
  }
  // A stream's record carries what a queue's message has as properties.
  for (const { name, value, encoding, masked } of m.headers) {
    if (BROKERS_OWN.test(name)) continue;
    const wrong = masked ? 'masked' : encoding === 'BASE64' ? 'not text' : propertyFault(m, name, value);
    if (wrong) missing.push(`${name} (${wrong})`);
    else props.push({ id: randomId(), k: name, v: value });
  }
  // 4 is what a message has when nobody chose, and a broker without priorities says 0.
  if (m.priority != null && m.priority !== 4 && m.priority !== 0) missing.push(`priority ${m.priority}`);
  if (m.expiration) missing.push('expiry');
  if (m.contentType) missing.push('content type');
  if (m.bodyCompression) missing.push(`${m.bodyCompression} compression`);

  return {
    values: {
      kind: m.bodyEncoding === 'BASE64' ? 'BYTES' : m.type === BYTES ? 'UTF8' : 'TEXT',
      durable: m.durable ?? true,
      body: fault ? '' : (m.body ?? ''),
      props,
      routingKey: '',
      correlationId,
      groupId,
      replyTo,
    },
    missing,
    origin: ORIGINS.map((name) => m.stringProperties[name]).find((value) => value && !CUT.test(value)),
  };
}

const EMPTY: SideState = { encoding: 'NONE', content: '', version: '', messageName: '' };

/** A decoded record as JSON text, exactly as the server wrote it when it did. */
function decodedText(decoded: MessageDetailView['decoded']): string | undefined {
  if (decoded?.record == null) return undefined;
  return decoded.serialized ?? JSON.stringify(decoded.record, null, 2);
}

/** The produce form of a log's record: a decoded side as its JSON, so that it can be edited, and any other as it is. */
export function produceDraftOf(m: MessageDetailView): Draft<ProduceForm> {
  const missing: string[] = [];
  const side = (
    raw: string | null | undefined,
    encoding: string | null | undefined,
    decoded: MessageDetailView['decoded'],
  ): SideState => {
    const json = decodedText(decoded);
    if (json !== undefined) return { ...EMPTY, encoding: 'REGISTRY', content: json };
    if (raw == null) return EMPTY;
    return { ...EMPTY, encoding: encoding === 'BASE64' ? 'BASE64' : 'TEXT', content: raw };
  };

  const keyMasked = maskedAt(m, 'HEADER', 'key');
  if (keyMasked) missing.push('key (masked)');
  const fault = bodyFault(m);
  if (fault) missing.push(`value (${fault})`);

  if (m.bodyCompression) missing.push(`${m.bodyCompression} compression`);

  const headers: ProduceForm['headers'] = [];
  for (const { name, value, encoding, masked } of m.headers) {
    if (FAILURE_HEADER.test(name)) continue;
    if (masked) missing.push(`${name} (masked)`);
    else headers.push({ id: randomId(), name, value, encoding });
  }

  return {
    values: {
      partition: '',
      key: keyMasked ? EMPTY : side(m.key, m.keyEncoding, m.decodedKey),
      // An empty text, never a tombstone: a value that could not be read must not become a delete.
      value: fault
        ? { ...EMPTY, encoding: 'TEXT' }
        : m.tombstone
          ? EMPTY
          : side(m.body ?? '', m.bodyEncoding, m.decoded),
      headers,
    },
    missing,
    origin: ORIGIN_TOPICS.map(
      (name) => m.headers.find((h) => h.name === name && !h.masked && h.encoding === 'TEXT')?.value,
    ).find(Boolean),
  };
}
