import type { components } from '../../kernel/api/schema.d.ts';
import type { HeaderView, MessageSummaryView } from './api.ts';

type Decoded = components['schemas']['DecodedRecordView'];

/**
 * One governed record as the screen shows it. A browsed row carries no headers or decoded values, only their
 * count and the preview; a followed record carries them.
 */
export interface ExportRecord {
  row: MessageSummaryView;
  headers?: HeaderView[];
  decoded?: Decoded | null;
  decodedKey?: Decoded | null;
}

/**
 * Export of the records in view, as the server governed them: a masked value is written as its marker, never
 * the content. Nothing is read again, so the file holds exactly the rows on screen.
 */

/** A browsed row as an export record: the governed headers and decoded values it carries come along. */
export function fromRow(row: MessageSummaryView): ExportRecord {
  return { row, headers: row.headers ?? undefined, decoded: row.decoded, decodedKey: row.decodedKey };
}

/** A decoded record as text, or nothing when the schema did not decode it. */
function decodedText(decoded: Decoded | null | undefined): string | undefined {
  if (!decoded || decoded.record === undefined) return undefined;
  return decoded.serialized ?? JSON.stringify(decoded.record);
}

const FIELDS: { key: string; of: (record: ExportRecord) => unknown }[] = [
  { key: 'partition', of: (r) => r.row.partition },
  { key: 'offset', of: (r) => r.row.position },
  { key: 'timestamp', of: (r) => (r.row.timestamp ? new Date(r.row.timestamp).toISOString() : '') },
  { key: 'key', of: (r) => decodedText(r.decodedKey) ?? r.row.key },
  { key: 'keyEncoding', of: (r) => r.row.keyEncoding },
  { key: 'value', of: (r) => (r.row.tombstone ? '' : (decodedText(r.decoded) ?? r.row.bodyPreview)) },
  { key: 'tombstone', of: (r) => r.row.tombstone },
  { key: 'size', of: (r) => r.row.size },
  { key: 'headerCount', of: (r) => r.row.headerCount },
  { key: 'headers', of: (r) => (r.headers ? JSON.stringify(r.headers) : '') },
];

/** A cell that starts with one of these is read by a spreadsheet as a formula. */
const FORMULA_START = /^[=+\-@\t\r]/;

/**
 * RFC 4180: quote everything, double the quotes inside. A text a spreadsheet would run as a formula (a record's key
 * or value is whatever a producer wrote) gets a leading apostrophe, so it opens as text.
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

export function toCsv(records: ExportRecord[]): string {
  const header = FIELDS.map((f) => f.key).join(',');
  const body = records.map((record) => FIELDS.map((f) => csvCell(f.of(record))).join(','));
  return [header, ...body].join('\r\n');
}

export function toJson(records: ExportRecord[]): string {
  return JSON.stringify(
    records.map((record) => ({
      ...Object.fromEntries(FIELDS.filter((f) => f.key !== 'headers').map((f) => [f.key, f.of(record)])),
      headers: record.headers ?? null,
    })),
    null,
    2,
  );
}

/** A file name from the topic's words, safe on every file system. */
export function exportName(topic: string, format: 'csv' | 'json'): string {
  return `${topic.replaceAll(/[^A-Za-z0-9._-]+/g, '-')}-records.${format}`;
}
