/**
 * The API's problem types as pages (ADR-0260). `docs/problems.json` is written by the backend's
 * `ProblemCatalogueTest` from the types the code declares; every API error's `type` URI is
 * `https://rahdar.dev/problems/<slug>`, so each type gets a page at exactly that address, and
 * `/problems/` lists them. A type page is for a client that follows its `type` URI, so it is not offered to
 * search engines (`noindex`, see `config.ts`); the index is.
 */
export interface ProblemEntry {
  slug: string;
  title: string;
  statuses: number[];
  description: string;
  module: string;
}

export interface ProblemCatalogue {
  schema: number;
  types: ProblemEntry[];
}

const SLUG = /^[a-z][a-z0-9]*(-[a-z0-9]+)*$/;

/** The catalogue as the backend wrote it, or the reason it cannot be used. */
export function parseCatalogue(text: string): ProblemCatalogue {
  const value = JSON.parse(text) as ProblemCatalogue;
  if (value.schema !== 1 || !Array.isArray(value.types) || value.types.length === 0) {
    throw new Error('docs/problems.json: expected { schema: 1, types: [...] } with at least one type');
  }
  const seen = new Set<string>();
  for (const t of value.types) {
    if (!SLUG.test(t.slug) || seen.has(t.slug)) throw new Error(`docs/problems.json: bad or repeated slug ${t.slug}`);
    seen.add(t.slug);
    if (!t.title || !t.description || !Array.isArray(t.statuses) || t.statuses.length === 0) {
      throw new Error(`docs/problems.json: ${t.slug} needs a title, a description and statuses`);
    }
  }
  return value;
}

/** `409`, `400, 409`, or `any 4xx` for a type that stands for a whole class of errors. */
export function statusLabel(statuses: number[]): string {
  if (statuses.length > 6) {
    if (statuses.every((s) => s >= 400 && s < 500)) return 'any 4xx';
    if (statuses.every((s) => s >= 500 && s < 600)) return 'any 5xx';
  }
  return [...statuses].sort((a, b) => a - b).join(', ');
}

/** Prose that VitePress would otherwise read as a Vue element or an interpolation. */
const safe = (text: string): string => text.replace(/</g, '&lt;').replace(/\{\{/g, '&#123;&#123;');
const clip = (text: string, max = 155): string => {
  const one = text.replace(/\s+/g, ' ').replace(/"/g, '”').trim();
  if (one.length <= max) return one;
  const cut = one.slice(0, max - 1);
  return cut.slice(0, cut.lastIndexOf(' ')).replace(/[,;:.]$/, '') + '…';
};
const quote = (text: string): string => JSON.stringify(text);

const AREAS: Record<string, string> = {
  'kernel.core': 'Every endpoint',
  'kernel.security': 'Sign-in, sessions and tokens',
  'kernel.approval': 'The approval gate',
  'kernel.plugin': 'Plugins at run time',
  'kernel.settings': 'Settings',
  'platform.broker': 'Broker connections and refusals',
  'platform.clusters': 'Clusters',
  'feature.sql': 'SQL console',
  'feature.plugins': 'Plugin administration',
  'feature.transfer': 'Message transfer',
  'feature.bulk': 'Bulk operations',
  'feature.messages': 'Messages',
};
const area = (module: string): string =>
  AREAS[module] ?? module.split('.').pop()!.replace(/^./, (c) => c.toUpperCase());

/** One page per type, and the index, as file name to Markdown. */
export function renderProblemPages(catalogue: ProblemCatalogue, origin: string): Record<string, string> {
  const pages: Record<string, string> = {};
  const types = [...catalogue.types].sort((a, b) => a.slug.localeCompare(b.slug));

  const groups = new Map<string, ProblemEntry[]>();
  for (const t of types) groups.set(area(t.module), [...(groups.get(area(t.module)) ?? []), t]);
  const sections = [...groups.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([name, rows]) =>
      [
        `## ${name}`,
        '',
        '| Type | Status | Title |',
        '| --- | --- | --- |',
        ...rows.map((t) => `| [\`${t.slug}\`](${t.slug}) | ${statusLabel(t.statuses)} | ${safe(t.title)} |`),
      ].join('\n'),
    );
  pages['index.md'] = [
    '---',
    'title: "API problem types"',
    'seoTitle: "Rahdar API problem types: every error type and what to do"',
    `description: ${quote('Every error the Rahdar API returns carries a stable type URI. This is the list of types, with the statuses they answer with and what to do about each.')}`,
    'outline: false',
    '---',
    '',
    '# API problem types',
    '',
    'Every error from the Rahdar API is an `application/problem+json` document ([RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)).',
    `Its \`type\` is a stable URI, \`${origin}problems/<slug>\`, and it opens the page below that describes it.`,
    'Switch on the `type`, not on `title` or `detail`: the title is fixed for each type, and the detail is for people and may change wording between releases.',
    '',
    '```json',
    '{',
    `  "type": "${origin}problems/stale-preview",`,
    '  "title": "The preview is stale",',
    '  "status": 412,',
    '  "detail": "The cluster changed after the preview. Preview again."',
    '}',
    '```',
    '',
    ...sections.flatMap((s) => [s, '']),
  ].join('\n');

  for (const t of types) {
    pages[`${t.slug}.md`] = [
      '---',
      `title: ${quote(`${t.slug}: ${t.title}`)}`,
      `description: ${quote(clip(t.description))}`,
      'outline: false',
      '---',
      '',
      `# \`${t.slug}\``,
      '',
      `**${safe(t.title)}.** HTTP status: ${statusLabel(t.statuses)}.`,
      '',
      safe(t.description),
      '',
      `Type URI: \`${origin}problems/${t.slug}\``,
      '',
      '[All problem types](./)',
      '',
    ].join('\n');
  }
  return pages;
}
