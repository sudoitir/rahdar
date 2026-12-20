import type { Completion, CompletionContext, CompletionResult } from '@codemirror/autocomplete';

import type { SearchCatalogue, SearchClusterRef, SearchFields, SearchFieldsRequest } from './api.ts';
import { SYSTEM_WORD } from './scopeLabels.ts';

/** How many subscriptions of one cluster the list offers before it says to type to narrow (design 2.4). */
export const SUBSCRIPTION_LIMIT = 500;

/** How long the editor waits after a keystroke before asking the server for sampled names. */
export const COMPLETION_DEBOUNCE_MS = 150;

/** How long a sampled answer is waited for; after it the static items alone are shown. */
export const COMPLETION_TIMEOUT_MS = 2000;

/** The last row of every sampled section: where the names came from, and what policy did to them. */
export const SAMPLED_NOTE = 'From a few sampled messages; masked where policy masks.';

export const NARROW_NOTE = 'Type to narrow';

/** What the editor's completion reads; the page supplies it from the queries it already holds. */
export interface CompletionData {
  catalogue: SearchCatalogue | undefined;
  /** Every cluster the viewer can see, and whether the viewer may read its messages. */
  clusters: readonly { cluster: SearchClusterRef; readable: boolean }[];
  /** The names of the subscriptions of the clusters in scope (their cached lists; at most the limit each). */
  subscriptions: (clusterIds: readonly string[]) => Promise<string[]>;
  fields: (request: SearchFieldsRequest) => Promise<SearchFields>;
  /** The clusters the query is scoped to now; null for all. */
  scope: () => string[] | null;
  /** The text after FROM, for the field samples. */
  source: () => string;
}

/** Where the cursor is, read from the text before it. `prefix` is what has been typed of the word being completed. */
export type Position =
  | { kind: 'from'; prefix: string }
  | { kind: 'cluster'; prefix: string; quoted: boolean }
  | { kind: 'system'; prefix: string; quoted: boolean }
  | { kind: 'names'; field: 'PROPERTY' | 'HEADER' | 'JSON_PATH'; prefix: string }
  | { kind: 'value'; field: string; prefix: string; quoted: boolean }
  | { kind: 'general'; prefix: string };

// The name may be opened with a double quote: a wildcard has to be quoted (`FROM "orders.*"`).
const FROM = /\bfrom\s+"?([\w.*#>$-]*)$/i;
const PROPS = /\bprops\.([\w.-]*)$/i;
const HEADERS = /\bheaders\.([\w.-]*)$/i;
const JSON_PATH = /body\s*->>\s*'([^']*)$/i;

// The three readings below end at the cursor, so each scans back from the end of the text: a pattern anchored there
// retries from every start and backtracks on a long run of spaces.
const SPACE = /\s/;
const WORD = /\w/;
const COMPARATORS = ['>=', '<=', '<>', '!=', '=', '>', '<'];

function skipSpaceBack(text: string, at: number): number {
  let i = at;
  while (i > 0 && SPACE.test(text.charAt(i - 1))) i -= 1;
  return i;
}

/** Where the whole word `word` that ends at `end` starts, in any case, or -1. */
function wordEndingAt(text: string, end: number, word: string): number {
  const start = end - word.length;
  if (start < 0 || text.slice(start, end).toLowerCase() !== word) return -1;
  return start > 0 && WORD.test(text.charAt(start - 1)) ? -1 : start;
}

/** Whether `head` ends with `word`, an operator that takes a value or a list, and the space after it. */
function endsWithOperator(head: string, word: string): boolean {
  const end = skipSpaceBack(head, head.length);
  const last = head.charAt(end - 1);
  let op = -1;
  if (last === '=') op = head.charAt(end - 2) === '!' ? end - 2 : end - 1;
  else if (last === '>' && head.charAt(end - 2) === '<') op = end - 2;
  if (op >= 0) return wordEndingAt(head, skipSpaceBack(head, op), word) >= 0;
  if (last !== '(' && last !== ',') return false;
  // A list: back to its opening parenthesis, which a closed one in between rules out.
  let open = end - 1;
  while (open >= 0 && head.charAt(open) !== '(') {
    if (head.charAt(open) === ')') return false;
    open -= 1;
  }
  const inEnd = skipSpaceBack(head, open);
  if (open < 0 || head.slice(inEnd - 2, inEnd).toLowerCase() !== 'in') return false;
  const gap = skipSpaceBack(head, inEnd - 2);
  const not = gap < inEnd - 2 ? wordEndingAt(head, gap, 'not') : -1;
  if (not >= 0 && wordEndingAt(head, skipSpaceBack(head, not), word) >= 0) return true;
  return wordEndingAt(head, gap, word) >= 0;
}

/** `word = x` with no quote or list before the cursor: the text after the operator. */
function afterInlineOperator(segment: string, word: string): string | null {
  const find = new RegExp(word, 'gi');
  for (let hit = find.exec(segment); hit; hit = find.exec(segment)) {
    if (hit.index > 0 && WORD.test(segment.charAt(hit.index - 1))) continue;
    let i = hit.index + word.length;
    while (SPACE.test(segment.charAt(i))) i += 1;
    const op = ['<>', '!=', '='].find((o) => segment.startsWith(o, i));
    if (op) return segment.slice(i + op.length).trimStart();
  }
  return null;
}

/** The value being typed after `cluster =`, `cluster IN (…, ` and the like, for the column `word`. */
function scopeValue(before: string, word: string): { prefix: string; quoted: boolean } | null {
  let mark = before.length - 1;
  while (mark >= 0 && !"',()".includes(before.charAt(mark))) mark -= 1;
  const char = before.charAt(mark);
  if (char === "'" && endsWithOperator(before.slice(0, mark), word)) {
    return { prefix: before.slice(mark + 1), quoted: true };
  }
  if ((char === ',' || char === '(') && endsWithOperator(before.slice(0, mark + 1), word)) {
    return { prefix: before.slice(mark + 1).trimStart(), quoted: false };
  }
  const inline = afterInlineOperator(before.slice(mark + 1), word);
  return inline === null ? null : { prefix: inline, quoted: false };
}

/** The field of a comparison, when `text` ends with it: `props.x`, `headers.x`, a column, or `body ->> 'path'`. */
function fieldEndingText(text: string): string | null {
  const end = text.length;
  if (text.endsWith("'")) {
    const open = end > 1 ? text.lastIndexOf("'", end - 2) : -1;
    if (open < 0) return null;
    const arrow = skipSpaceBack(text, open);
    if (text.slice(arrow - 3, arrow) !== '->>') return null;
    const body = wordEndingAt(text, skipSpaceBack(text, arrow - 3), 'body');
    return body < 0 ? null : text.slice(body);
  }
  let start = end;
  while (start > 0 && /[\w.-]/.test(text.charAt(start - 1))) start -= 1;
  const run = text.slice(start).toLowerCase();
  const named = ['props.', 'headers.']
    .map((prefix) => ({ prefix, at: run.indexOf(prefix) }))
    .filter(({ prefix, at }) => at >= 0 && run.length > at + prefix.length)
    .map(({ at }) => at);
  if (named.length > 0) return text.slice(start + Math.min(...named));
  let id = end;
  while (id > 0 && WORD.test(text.charAt(id - 1))) id -= 1;
  while (id < end && !/[A-Za-z_]/.test(text.charAt(id))) id += 1;
  return id < end ? text.slice(id) : null;
}

/** The field when `head` ends with it, a comparison operator and the space after. */
function fieldOfComparison(head: string): string | null {
  const end = skipSpaceBack(head, head.length);
  const op = [...COMPARATORS, 'like'].find((c) => head.slice(end - c.length, end).toLowerCase() === c);
  return op === undefined ? null : fieldEndingText(head.slice(0, skipSpaceBack(head, end - op.length)));
}

/** A value being typed after a comparison: its field, whether it is quoted, and what is typed so far. */
function valueTyped(before: string): { field: string; quoted: boolean; prefix: string } | null {
  let start = before.length;
  while (start > 0 && !/[\s']/.test(before.charAt(start - 1))) start -= 1;
  const prefix = before.slice(start);
  const quoted = before.charAt(start - 1) === "'";
  const head = before.slice(0, quoted ? start - 1 : start);
  const field = fieldOfComparison(head);
  if (field !== null) return { field, quoted, prefix };
  // The operator is the first characters typed, or has no space around it: `x =` then `>1`, or `x=ab`.
  for (let i = quoted ? 1 : 0; i < prefix.length; i += 1) {
    // \`like\` is a word, so it is read as the operator only with its field before it, across a space.
    for (const c of i === 0 ? [...COMPARATORS, 'like'] : COMPARATORS) {
      if (prefix.slice(i, i + c.length).toLowerCase() !== c) continue;
      const named =
        i === 0 ? fieldEndingText(before.slice(0, skipSpaceBack(before, start))) : fieldEndingText(prefix.slice(0, i));
      if (named !== null) return { field: named, quoted: false, prefix: prefix.slice(i + c.length) };
    }
  }
  return null;
}

/** Reads the cursor's position in the query from the text before it. Pure. */
export function positionIn(before: string): Position {
  const from = FROM.exec(before);
  if (from) return { kind: 'from', prefix: from[1] ?? '' };
  const cluster = scopeValue(before, 'cluster');
  if (cluster) return { kind: 'cluster', ...cluster };
  const system = scopeValue(before, 'system');
  if (system) return { kind: 'system', ...system };
  const json = JSON_PATH.exec(before);
  if (json) return { kind: 'names', field: 'JSON_PATH', prefix: json[1] ?? '' };
  const props = PROPS.exec(before);
  if (props) return { kind: 'names', field: 'PROPERTY', prefix: props[1] ?? '' };
  const headers = HEADERS.exec(before);
  if (headers) return { kind: 'names', field: 'HEADER', prefix: headers[1] ?? '' };
  const value = valueTyped(before);
  if (value) return { kind: 'value', ...value, field: value.field.replace(/\s+/g, '') };
  let word = before.length;
  while (word > 0 && /[\w.]/.test(before.charAt(word - 1))) word -= 1;
  return { kind: 'general', prefix: before.slice(word) };
}

const SYSTEMS = Object.keys(SYSTEM_WORD);

/** The info row that ends a section: shown, never selectable. */
function note(label: string): Completion {
  return { label, type: 'text', apply: () => undefined, boost: -99 };
}

/** The columns of a log's records: offered only when a cluster in scope has them, since elsewhere they are NULL. */
const LOG_COLUMNS: ReadonlySet<string> = new Set(['key', 'partition', 'offset']);

/** The systems of the clusters a query reads: the scope, or every cluster the viewer can read. */
function systemsInScope(data: CompletionData): ReadonlySet<string> {
  const scope = data.scope();
  return new Set(
    data.clusters
      .filter((c) => (scope ? scope.includes(c.cluster.id) : c.readable))
      .map((c) => c.cluster.system as string),
  );
}

function staticOptions(data: CompletionData): Completion[] {
  const catalogue = data.catalogue;
  if (!catalogue) return [];
  const inScope = systemsInScope(data);
  return [
    ...catalogue.columns
      .filter((c) => !LOG_COLUMNS.has(c.name) || c.systems.some((s) => inScope.has(s)))
      .map<Completion>((c) => ({
        label: c.name,
        type: 'property',
        detail: c.systems.map((s) => SYSTEM_WORD[s]).join(', '),
        info: c.description,
      })),
    ...catalogue.functions.map<Completion>((f) => ({
      label: `${f.name}(`,
      type: 'function',
      detail: f.signature,
      info: f.description,
    })),
    ...catalogue.keywords.map<Completion>((k) => ({ label: k, type: 'keyword', boost: -5 })),
    { label: 'props.', type: 'namespace', detail: 'an application property, by name' },
    { label: 'headers.', type: 'namespace', detail: 'a header, by name' },
  ];
}

function sampled(items: SearchFields['items']): Completion[] {
  // A masked value is shown as the server returned it: the label is already the masked text.
  return [
    ...items.map<Completion>((i) => ({
      label: i.label,
      type: 'text',
      detail: i.masked ? 'Masked' : (i.detail ?? undefined),
    })),
    note(SAMPLED_NOTE),
  ];
}

/** The options for a position, or null when there are none to offer. Async because some sections are fetched. */
export async function optionsFor(position: Position, data: CompletionData): Promise<Completion[] | null> {
  switch (position.kind) {
    case 'general':
      return position.prefix === '' ? null : staticOptions(data);
    case 'from': {
      const clusterIds = data.scope() ?? data.clusters.filter((c) => c.readable).map((c) => c.cluster.id);
      const all = await data.subscriptions(clusterIds);
      const unique = [...new Set(all)];
      const shown = unique
        .slice(0, SUBSCRIPTION_LIMIT)
        .map<Completion>((name) => ({ label: name, type: 'class', detail: 'subscription' }));
      return unique.length >= SUBSCRIPTION_LIMIT ? [...shown, note(NARROW_NOTE)] : shown;
    }
    case 'cluster':
      return data.clusters.map<Completion>(({ cluster, readable }) => ({
        label: cluster.name,
        type: 'class',
        detail: readable
          ? `${SYSTEM_WORD[cluster.system]}${cluster.environment ? ` · ${cluster.environment}` : ''}`
          : 'No read permission',
        boost: readable ? 0 : -50,
        apply: position.quoted ? `${cluster.name}'` : `'${cluster.name}'`,
      }));
    case 'system':
      return SYSTEMS.map<Completion>((s) => ({
        label: s,
        type: 'enum',
        detail: SYSTEM_WORD[s as keyof typeof SYSTEM_WORD],
        apply: position.quoted ? `${s}'` : `'${s}'`,
      }));
    case 'names': {
      const answer = await data.fields({
        from: data.source(),
        clusterIds: data.scope(),
        kind: position.field,
        field: null,
        prefix: position.prefix,
      });
      return sampled(answer.items);
    }
    case 'value': {
      const answer = await data.fields({
        from: data.source(),
        clusterIds: data.scope(),
        kind: 'VALUE',
        field: position.field,
        prefix: position.prefix,
      });
      return sampled(answer.items).map((o) =>
        o.apply !== undefined || position.quoted ? o : { ...o, apply: `'${o.label.replaceAll("'", "''")}'` },
      );
    }
  }
}

function delay(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

const SLOW = Symbol('slow');

/**
 * The CodeMirror completion source (it replaces `lang-sql`'s). The context comes from the token before the cursor
 * (`positionIn`); a fetched section waits 150 ms for the typing to settle and gives up after 2 s, when only the
 * static items show.
 */
export function completionSource(getData: () => CompletionData) {
  return async (context: CompletionContext): Promise<CompletionResult | null> => {
    const line = context.state.doc.lineAt(context.pos);
    const before = context.state.doc.sliceString(0, context.pos);
    const position = positionIn(before);
    if (position.kind === 'general' && position.prefix === '' && !context.explicit) return null;
    const fetched = position.kind !== 'general' && position.kind !== 'cluster' && position.kind !== 'system';
    if (fetched) {
      await delay(COMPLETION_DEBOUNCE_MS);
      if (context.aborted) return null;
    }
    const data = getData();
    const result = await Promise.race([
      optionsFor(position, data).catch(() => null),
      delay(COMPLETION_TIMEOUT_MS).then(() => SLOW),
    ]);
    if (context.aborted || typeof result === 'symbol' || result === null) return null;
    const typed = position.prefix.length;
    return { from: Math.max(line.from, context.pos - typed), options: result, validFor: /^[\w.*#>$-]*$/ };
  };
}
