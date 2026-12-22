import type { MessagePageView, ScanView } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

type LogView = NonNullable<MessagePageView['log']>;

/** Where a browse of a partitioned log starts. */
export type BrowseFrom = 'earliest' | 'latest' | 'offset' | 'time';

export const BROWSE_FROM: { value: BrowseFrom; label: string }[] = [
  { value: 'earliest', label: 'Earliest records' },
  { value: 'latest', label: 'Latest records' },
  { value: 'offset', label: 'From an offset' },
  { value: 'time', label: 'From a time' },
];

/**
 * What a browse of a partitioned log asks for. {@code partition} null reads every partition. A number focuses one.
 * {@code at} continues a merged page, as {@code partition:offset} pairs. It is not one offset for every partition.
 */
export interface PartitionBrowse {
  partition: number | null;
  from: BrowseFrom;
  value?: string;
  at?: string;
}

/**
 * Characters the server writes into a continuation. The console does not parse owed offsets out of it.
 * A plus is absent on purpose: a query string would turn it into a space.
 */
const CONTINUATION_ALPHABET = /^[0-9:,.-]+$/;

/**
 * Long enough for every unfinished partition to name its offset and the offsets it still owes.
 * Anything longer is not a continuation this page can send back.
 */
const CONTINUATION_MAX = 65_536;

/**
 * The continuation to keep, or nothing. It must name a partition ({@code partition:offset}), stay inside
 * {@link CONTINUATION_ALPHABET}, and fit in {@link CONTINUATION_MAX}. A bare number is one offset, not a
 * continuation, so it is dropped and a bad link still opens.
 */
function continuationToken(at: string | undefined): string | undefined {
  if (!at || at.length > CONTINUATION_MAX || !at.includes(':') || !CONTINUATION_ALPHABET.test(at)) return undefined;
  return at;
}

/** The browse the address describes. Nothing in the address reads every partition from the earliest record. */
export function browseOf(search: { partition?: number; from?: string; value?: string; at?: string }): PartitionBrowse {
  const from = BROWSE_FROM.find((item) => item.value === search.from)?.value ?? 'earliest';
  const needsValue = from === 'offset' || from === 'time';
  const partition =
    typeof search.partition === 'number' && Number.isInteger(search.partition) && search.partition >= 0
      ? search.partition
      : null;
  return {
    partition,
    from,
    value: needsValue ? search.value : undefined,
    at: continuationToken(search.at),
  };
}

/**
 * A whole number from the address, or nothing. Null, blank and {@code all} read every partition.
 * {@code Number(null)} is 0, so absence must not become partition 0.
 */
function wholeNumber(value: unknown): number | undefined {
  if (value == null || value === '' || value === 'all') return undefined;
  const number = typeof value === 'number' ? value : Number(value);
  if (!Number.isInteger(number) || number < 0) return undefined;
  return number;
}

/** The start value an offset or a time browse keeps. Anything else is dropped. */
function startValue(from: BrowseFrom | undefined, value: unknown): string | undefined {
  if (from !== 'offset' && from !== 'time') return undefined;
  if (typeof value !== 'string' || value === '') return undefined;
  return value;
}

/** The part of the address that restores a browse. Invalid values are dropped, so a bad link still opens. */
export function browseAddress(raw: Record<string, unknown>): {
  partition?: number;
  from?: BrowseFrom;
  value?: string;
  at?: string;
  messagePartition?: number;
} {
  const out: {
    partition?: number;
    from?: BrowseFrom;
    value?: string;
    at?: string;
    messagePartition?: number;
  } = {};
  const partition = wholeNumber(raw.partition);
  if (partition !== undefined) out.partition = partition;
  const from = BROWSE_FROM.find((item) => item.value === raw.from)?.value;
  if (from) out.from = from;
  const value = startValue(from, raw.value);
  if (value !== undefined) out.value = value;
  const at = typeof raw.at === 'string' ? continuationToken(raw.at) : undefined;
  if (at !== undefined) out.at = at;
  const messagePartition = wholeNumber(raw.messagePartition);
  if (messagePartition !== undefined) out.messagePartition = messagePartition;
  return out;
}

/** What the browse asks the API for. A stream is one log, so it is always partition 0. */
export function messageQuery(
  partitioned: boolean,
  singleLog: boolean,
  browse: PartitionBrowse,
  search: { node?: string; filter?: string },
  page: number,
  size: number,
): {
  node?: string;
  filter?: string;
  page?: number;
  size: number;
  partition?: number;
  from?: string;
  value?: string;
  at?: string;
} {
  if (partitioned) {
    return {
      // A topic's filter is Rahdar's SQL WHERE, sent with the browse. A stream has none.
      filter: singleLog ? undefined : search.filter,
      partition: singleLog ? 0 : (browse.partition ?? undefined),
      from: browse.from,
      value: browse.value,
      at: singleLog ? undefined : browse.at,
      size,
    };
  }
  return { node: search.node, filter: search.filter, page, size };
}

/** A record with no timestamp, said in words. Zero is not a time. */
export const NO_TIMESTAMP = 'No timestamp';

/**
 * The order of a merged page: timestamp, then partition, then offset. A missing timestamp sorts last, and is not
 * treated as the epoch.
 */
export function orderLogRecords<T extends { timestamp?: number | null; partition?: number | null; position: string }>(
  rows: readonly T[],
): T[] {
  return [...rows].sort((left, right) => {
    const leftMissing = left.timestamp == null || left.timestamp <= 0;
    const rightMissing = right.timestamp == null || right.timestamp <= 0;
    if (leftMissing !== rightMissing) return leftMissing ? 1 : -1;
    if (!leftMissing && left.timestamp !== right.timestamp) return (left.timestamp ?? 0) - (right.timestamp ?? 0);
    const byPartition = (left.partition ?? 0) - (right.partition ?? 0);
    if (byPartition !== 0) return byPartition;
    return Number(left.position) - Number(right.position);
  });
}

/** The written time, or {@link NO_TIMESTAMP} when the record carries none. */
export function writtenLabel(value: number | null | undefined, withTime: (ms: number) => string): string {
  if (value == null || value <= 0) return NO_TIMESTAMP;
  return withTime(value);
}

/**
 * {@code partition:offset} pairs, in partition order. {@code partition:offset:end} stops before {@code end} so the
 * next read does not repeat a record already shown. {@code partition:offset::10} or
 * {@code partition:offset:end:10-12.14} names inclusive offsets before {@code offset} that are still to deliver.
 * The text is the merged page's continuation.
 */
export function formatResume(
  resume: readonly { partition: number; offset: number; end?: number | null; pending?: string | null }[],
): string {
  return [...resume]
    .sort((left, right) => left.partition - right.partition)
    .map((item) => {
      const pending = item.pending?.trim();
      if (pending) {
        const end = item.end != null ? String(item.end) : '';
        return `${item.partition}:${item.offset}:${end}:${pending}`;
      }
      return item.end != null ? `${item.partition}:${item.offset}:${item.end}` : `${item.partition}:${item.offset}`;
    })
    .join(',');
}

/** What is wrong with the value the start needs, or null; an offset is a whole number, a time an ISO-8601 instant. */
export function startProblem(from: BrowseFrom, value: string | undefined): string | null {
  if (from === 'offset') {
    return value && /^\d+$/.test(value.trim()) ? null : 'Enter the offset as a whole number, such as 120.';
  }
  if (from === 'time') {
    return value && !Number.isNaN(Date.parse(value.trim()))
      ? null
      : 'Enter the time as ISO-8601, such as 2026-10-28T09:30:00Z.';
  }
  return null;
}

/** What a log's filter may name, said under the field while it is in use. */
export const LOG_FILTER_HELP = 'SQL WHERE over key, partition, offset, timestamp, size, body and props.<name>';

const count = formatNumber;

function matchesLabel(matched: number): string {
  return `${count(matched)} ${matched === 1 ? 'match' : 'matches'}`;
}

/** What a filtered log page read, as a range: offsets of one partition, or a record count across several. */
export function scanRange(scan: ScanView): string {
  if (scan.partitions.length === 1) {
    const only = scan.partitions[0]!;
    return `offsets ${count(only.from)}–${count(only.to)} of partition ${only.partition}`;
  }
  const records = `${count(scan.scanned)} ${scan.scanned === 1 ? 'record' : 'records'}`;
  return scan.partitions.length === 0
    ? records
    : `${records} across ${formatNumber(scan.partitions.length)} partitions`;
}

/** What a filtered page read, its matches, and whether more may match, in words. */
export function scanSummary(scan: ScanView): string {
  const read = `Scanned ${scanRange(scan)}: ${matchesLabel(scan.matched)}.`;
  if (scan.exhausted) return `${read} Scanned to the end of the log.`;
  const only = scan.partitions.length === 1 ? scan.partitions[0] : undefined;
  return only ? `${read} More may match after ${count(only.to)}` : `${read} More may match.`;
}

/** One way on from a page of a log: what its button says, its whole name, and the browse it opens. */
export interface LogStep {
  label: string;
  name: string;
  to: PartitionBrowse;
}

/** The lowest offset the page read, or where the log ends when it read none. */
function firstOffset(page: MessagePageView, log: LogView): number {
  const scanned = page.scan?.partitions[0];
  if (scanned) return scanned.from;
  return page.data.length === 0 ? log.end : Math.min(...page.data.map((row) => Number(row.position)));
}

/** The ways on from a page of one partition, or of a stream: back to the records before it, on to the ones after. */
function stepsOfOne(browse: PartitionBrowse, page: MessagePageView, log: LogView, size: number): LogStep[] {
  const where = browse.partition == null ? '' : ` in partition ${browse.partition}`;
  const from = (offset: number): PartitionBrowse => ({
    partition: browse.partition,
    from: 'offset',
    value: String(offset),
  });
  const first = firstOffset(page, log);
  // A compacted log has gaps, so the first record can lie far past the offset asked for: from it the step back would
  // land on the same page again. It goes back from the offset asked for, by more than the gap it has just crossed.
  const asked = browse.from === 'offset' ? Number(browse.value) : Number.NaN;
  const base = asked >= log.start && asked < first ? asked : first;
  // A filtered read covers more records than it lists, so it goes back by as many as it read.
  const step = Math.max(size, page.scan?.scanned ?? 0);
  const back = Math.max(log.start, base - Math.max(step, 2 * (first - base)));
  // Past a gap nobody knows how many records the step crosses, so it is named as a jump and not as the page before:
  // where it holds more than a page, the way on from there shows the ones between.
  const jump = base - back > step;
  const earlier = jump
    ? { label: `Back to offset ${count(back)}`, name: `Back to offset ${count(back)}${where}, across a gap in the log` }
    : { label: 'Earlier records', name: `Earlier records${where}, from offset ${back}` };
  return [
    ...(base > log.start ? [{ ...earlier, to: from(back) }] : []),
    ...(log.next == null
      ? []
      : [{ label: 'Next records', name: `Next records${where}, from offset ${log.next}`, to: from(log.next) }]),
  ];
}

/**
 * The ways on from a page of a log, so that every record can be reached from every page. A merged page goes on from
 * each partition's own offset. The latest records end at the last of them, so what is older is read from the earliest.
 */
export function logSteps(browse: PartitionBrowse, page: MessagePageView | undefined, size: number): LogStep[] {
  const log = page?.log;
  if (!page || !log) return [];
  if (browse.partition != null || log.partition != null) return stepsOfOne(browse, page, log, size);
  if (log.resume && log.resume.length > 0) {
    const label = browse.from === 'latest' ? 'More records' : 'Next records';
    return [
      {
        label,
        name: `${label}, continuing each partition from its own offset`,
        to: { ...browse, at: formatResume(log.resume) },
      },
    ];
  }
  if (browse.from === 'earliest') return [];
  return [
    { label: 'From the earliest', name: 'Read from the earliest record', to: { partition: null, from: 'earliest' } },
  ];
}
