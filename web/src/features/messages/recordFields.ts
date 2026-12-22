import { looseFields, type JsonField } from '../../ui/looseJson.ts';
import type { MessageSummaryView } from './api.ts';

/** A field that most records of a page have, and so a column of its own. */
export interface SharedField {
  path: string;
  /** Its name alone where no other shared field has it, its whole path where the name does not say whose it is. */
  name: string;
  /** Every value is a number, so the column is one of figures. */
  numeric: boolean;
}

/** The most columns a body gives; what is past them is counted in the row. */
const MOST = 8;
const INSTANT = /^\d{4}-\d{2}-\d{2}T[\d:.]+Z?$/;
/** Names that say nothing without what they belong to. */
const BARE = new Set(['id', 'name', 'type', 'value', 'key', 'code', 'at']);

/** The record its topic's schema decoded, as text; the server governed it as it did the body. */
function decodedText({ decoded }: MessageSummaryView): string | undefined {
  if (decoded?.record == null) return undefined;
  return decoded.serialized ?? JSON.stringify(decoded.record);
}

/** What the list knows of a body: its text, and whether that is only the start of it. */
export function bodyOf(record: MessageSummaryView): { text: string | null; cut: boolean } {
  const decoded = decodedText(record);
  if (decoded !== undefined) return { text: decoded, cut: false };
  return { text: record.bodyPreview ?? null, cut: record.bodyTruncated };
}

const read = new WeakMap<MessageSummaryView, JsonField[]>();

/** The fields of the start of a body, read once for each record. */
export function fieldsOf(record: MessageSummaryView): JsonField[] {
  let fields = read.get(record);
  if (!fields) {
    const { text, cut } = bodyOf(record);
    fields = looseFields(text ?? '', cut);
    read.set(record, fields);
  }
  return fields;
}

export const isInstant = (value: string) => INSTANT.test(value);

/** Whether the row already says it: its key, or a time in the second it was written. */
function repeats({ value }: JsonField, { key, timestamp }: MessageSummaryView): boolean {
  if (value === key) return true;
  return isInstant(value) && timestamp != null && Math.abs(Date.parse(value) - timestamp) < 1_000;
}

const leafOf = (path: string) => path.slice(path.lastIndexOf('.') + 1);
/** One of a list, "lines.0.sku", which is no column: another record has more of them or none. */
const ofList = (path: string) => /(^|\.)\d+(\.|$)/.test(path);

/**
 * The fields at least half of the records have, in the order the bodies have them. Each stands in a column, so a value is
 * found by looking down and not by reading along; what the row says anyway, its key and its time, is left out.
 */
export function sharedFields(records: readonly MessageSummaryView[]): SharedField[] {
  const seen = new Map<string, { times: number; repeated: number; numeric: boolean }>();
  let readable = 0;
  for (const record of records) {
    const fields = fieldsOf(record);
    if (fields.length > 0) readable += 1;
    for (const field of fields) {
      if (ofList(field.path)) continue;
      const at = seen.get(field.path) ?? { times: 0, repeated: 0, numeric: true };
      at.times += 1;
      if (repeats(field, record)) at.repeated += 1;
      if (!/^-?\d+(\.\d+)?$/.test(field.value)) at.numeric = false;
      seen.set(field.path, at);
    }
  }
  const shared = [...seen]
    .filter(([, at]) => at.times * 2 >= readable && at.repeated * 2 < at.times)
    .slice(0, MOST)
    .map(([path, { numeric }]) => ({ path, numeric }));
  const times = new Map<string, number>();
  for (const { path } of shared) times.set(leafOf(path), (times.get(leafOf(path)) ?? 0) + 1);
  return shared.map(({ path, numeric }) => {
    const leaf = leafOf(path);
    return { path, numeric, name: BARE.has(leaf) || (times.get(leaf) ?? 0) > 1 ? path : leaf };
  });
}

/** The fields of a record that no column has and the row does not say. */
export function restOf(record: MessageSummaryView, shared: readonly SharedField[]): JsonField[] {
  const columns = new Set(shared.map((f) => f.path));
  return fieldsOf(record).filter((f) => !columns.has(f.path) && !repeats(f, record));
}
