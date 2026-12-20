import { nameOf } from '../../kernel/api/resourceId.ts';
import type { SearchRow } from './api.ts';

/**
 * Export of the rows currently in view, not of the query.
 *
 * <p>That distinction is the whole honesty of this feature. A result may be a prefix of the answer: bounded by the row
 * limit, by the scan cap, by a cluster that did not answer, or by a tail's own view bound. Re-running the query on the
 * server to produce a "complete" file would be a second fan-out the operator did not ask for, and would quietly answer a
 * different question. So what is written is exactly what is on screen, and the caller says so beside the control.
 */

/** The columns an export carries, in the order they appear. */
const FIELDS: { key: string; of: (row: SearchRow) => unknown }[] = [
  { key: 'cluster', of: (r) => r.clusterName },
  { key: 'system', of: (r) => r.system },
  { key: 'source', of: (r) => r.source },
  { key: 'origin', of: (r) => r.origin },
  { key: 'node', of: (r) => r.nodeName },
  { key: 'subscription', of: (r) => nameOf(r.subscription) },
  { key: 'destination', of: (r) => nameOf(r.destination) },
  { key: 'messageId', of: (r) => r.messageId },
  { key: 'sourceMessageId', of: (r) => r.sourceMessageId },
  { key: 'timestamp', of: (r) => timestampOf(r.timestamp) },
  { key: 'priority', of: (r) => r.priority },
  { key: 'durable', of: (r) => r.durable },
  { key: 'size', of: (r) => r.size },
  { key: 'correlationId', of: (r) => r.correlationId },
  { key: 'groupId', of: (r) => r.groupId },
  { key: 'replyTo', of: (r) => r.replyTo },
  { key: 'body', of: (r) => r.body },
  { key: 'bodyTruncated', of: (r) => r.bodyTruncated },
  { key: 'properties', of: (r) => JSON.stringify(r.properties ?? {}) },
];

/**
 * A producer's timestamp is whatever it wrote, and one outside the range of a Date (above 8.64e15 ms) has no ISO form:
 * `toISOString` throws on it and would fail the whole export. That one cell carries the raw number instead.
 */
function timestampOf(timestamp: number | null | undefined): unknown {
  if (!timestamp) return '';
  const date = new Date(timestamp);
  return Number.isFinite(date.getTime()) ? date.toISOString() : timestamp;
}

/** A cell that starts with one of these is read by a spreadsheet as a formula. */
const FORMULA_START = /^[=+\-@\t\r]/;

/**
 * RFC 4180: quote everything, double the quotes inside. A text a spreadsheet would run as a formula (a message body and
 * its properties are whatever a producer wrote) gets a leading apostrophe, so it opens as text.
 */
function csvCell(value: unknown): string {
  if (value === null || value === undefined) return '';
  if (typeof value === 'string') {
    const safe = FORMULA_START.test(value) ? `'${value}` : value;
    return `"${safe.replaceAll('"', '""')}"`;
  }
  const text = typeof value === 'number' || typeof value === 'boolean' ? String(value) : JSON.stringify(value);
  return `"${text.replaceAll('"', '""')}"`;
}

export function toCsv(rows: SearchRow[]): string {
  const header = FIELDS.map((f) => f.key).join(',');
  const body = rows.map((row) => FIELDS.map((f) => csvCell(f.of(row))).join(','));
  return [header, ...body].join('\r\n');
}

export function toJson(rows: SearchRow[]): string {
  return JSON.stringify(
    rows.map((row) => Object.fromEntries(FIELDS.map((f) => [f.key, f.of(row)]))),
    null,
    2,
  );
}
