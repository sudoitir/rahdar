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
const CLUSTER = /\bcluster\s*(?:=|<>|!=|(?:not\s+)?in\s*\((?:[^)]*,)?)\s*('?)([^',()]*)$/i;
const SYSTEM = /\bsystem\s*(?:=|<>|!=|(?:not\s+)?in\s*\((?:[^)]*,)?)\s*('?)([^',()]*)$/i;
const PROPS = /\bprops\.([\w.-]*)$/i;
const HEADERS = /\bheaders\.([\w.-]*)$/i;
const JSON_PATH = /body\s*->>\s*'([^']*)$/i;
const VALUE =
  /((?:props|headers)\.[\w.-]+|[A-Za-z_]\w*|body\s*->>\s*'[^']*')\s*(?:=|<>|!=|>=|<=|>|<|like)\s*('?)([^'\s]*)$/i;

/** Reads the cursor's position in the query from the text before it. Pure. */
export function positionIn(before: string): Position {
  const from = FROM.exec(before);
  if (from) return { kind: 'from', prefix: from[1] ?? '' };
  const cluster = CLUSTER.exec(before);
  if (cluster) return { kind: 'cluster', prefix: cluster[2] ?? '', quoted: cluster[1] === "'" };
  const system = SYSTEM.exec(before);
  if (system) return { kind: 'system', prefix: system[2] ?? '', quoted: system[1] === "'" };
  const json = JSON_PATH.exec(before);
  if (json) return { kind: 'names', field: 'JSON_PATH', prefix: json[1] ?? '' };
  const props = PROPS.exec(before);
  if (props) return { kind: 'names', field: 'PROPERTY', prefix: props[1] ?? '' };
  const headers = HEADERS.exec(before);
  if (headers) return { kind: 'names', field: 'HEADER', prefix: headers[1] ?? '' };
  const value = VALUE.exec(before);
  if (value)
    return {
      kind: 'value',
      field: (value[1] ?? '').replace(/\s+/g, ''),
      prefix: value[3] ?? '',
      quoted: value[2] === "'",
    };
  return { kind: 'general', prefix: /[\w.]*$/.exec(before)?.[0] ?? '' };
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
