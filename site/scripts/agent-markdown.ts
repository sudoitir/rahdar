/**
 * Markdown copies of the site's pages for agents and AI search, and the llms.txt indexes (ADR-0276). Pure: text in,
 * text out, so every rule is tested with a few strings. `config.ts` writes the files at the end of the build and
 * `built-site.ts` demands them.
 *
 * A page's copy lives at its source path: `guide/kafka.md` answers at `/guide/kafka.md`, `fa/blog/x.md` at
 * `/fa/blog/x.md`, and an index page at `/guide/index.md`.
 */

/** The home pages and the blog indexes: a layout and a Vue list, with no Markdown prose to copy. */
export const NO_COPY = /^(?:(?:fa|zh)\/)?(?:index|blog\/index)\.(?:md|html)$/;

/**
 * Whether a page has a Markdown copy: every page that asks to be indexed except the home and the blog indexes.
 * `noindex` is the config's own rule for what stays out of search, so a copy never outlives the page's indexing.
 */
export function hasMarkdownCopy(relativePath: string, noindex: RegExp, layout?: unknown): boolean {
  return relativePath.endsWith('.md') && layout !== 'product' && !NO_COPY.test(relativePath) && !noindex.test(relativePath);
}

/** `guide/index.md` is `/guide/`, `guide/kafka.md` is `/guide/kafka`: the address that answers 200 with clean URLs. */
export const pagePath = (relativePath: string): string =>
  '/' + relativePath.replace(/(^|\/)index\.md$/, '$1').replace(/\.md$/, '');

/** `origin` ends with a slash: `https://rahdar.dev/`. */
export const canonicalOf = (origin: string, relativePath: string): string => origin + pagePath(relativePath).slice(1);
export const copyUrlOf = (origin: string, relativePath: string): string => origin + relativePath;

export interface CopyInput {
  origin: string;
  /** The page's source path under `src/`: `guide/kafka.md`. */
  relativePath: string;
  title: string;
  /** A post's date, `2026-12-21`. */
  published?: string;
  /** The page's Markdown; a frontmatter block at its start is dropped. */
  body: string;
}

export interface Copy {
  text: string;
  /** The distinct absolute links of the page, in order of first appearance. */
  references: Array<{ text: string; url: string }>;
}

const FENCE = /^\s*(`{3,}|~{3,})/;
const ANCHOR = /^(#{1,6}\s.*?)\s*\{#[^}\s]+\}\s*$/;
const LINK = /(!?)\[((?:[^\[\]]|\[[^\]]*\])*)\]\(\s*(<[^>]*>|[^)\s]*)((?:\s+(?:"[^"]*"|'[^']*'))?)\s*\)/g;
const DEFINITION = /^(\s{0,3}\[[^\]]+\]:\s*)(\S+)/;
const ATTRIBUTE = /\b(href|src)=("([^"]*)"|'([^']*)')/g;
const SCHEME = /^[a-z][a-z0-9+.-]*:/i;

/** The pages this copy links to are the site's, whose Markdown source path is not an address: `a.md` is `/a`. */
function absolute(url: string, canonical: string, origin: string): string {
  if (url === '' || SCHEME.test(url)) return url;
  if (url.startsWith('//')) return 'https:' + url;
  if (url.startsWith('#')) return canonical + url;
  let resolved: URL;
  try {
    resolved = new URL(url, canonical);
  } catch {
    return url;
  }
  if (resolved.origin === new URL(origin).origin) {
    resolved.pathname = resolved.pathname.replace(/(^|\/)index(?:\.md)?$/, '$1').replace(/\.md$/, '');
  }
  return resolved.href;
}

const plain = (text: string): string =>
  text
    .replace(/!\[[^\]]*\]\([^)]*\)/g, '')
    .replace(/[*_`]/g, '')
    .replace(/\s+/g, ' ')
    .trim();

/** Rewrites the links, images and HTML addresses of one stretch of prose that is not code, and records the links. */
function rewrite(text: string, canonical: string, origin: string, found: Map<string, string>): string {
  const done = text.replace(LINK, (_m, bang: string, label: string, target: string, title: string) => {
    const wrapped = target.startsWith('<') && target.endsWith('>');
    const url = absolute(wrapped ? target.slice(1, -1) : target, canonical, origin);
    const inner = rewrite(label, canonical, origin, found);
    if (!bang && /^https?:/i.test(url) && url.split('#')[0] !== canonical && !found.has(url)) {
      found.set(url, plain(label) || url);
    }
    return `${bang}[${inner}](${wrapped ? '<' + url + '>' : url}${title})`;
  });
  return done.replace(ATTRIBUTE, (_m, name: string, quoted: string, dq?: string, sq?: string) => {
    const value = dq ?? sq ?? '';
    const q = quoted[0];
    return `${name}=${q}${absolute(value, canonical, origin)}${q}`;
  });
}

/** The same, line by line, leaving inline code as it is. */
function rewriteLine(line: string, canonical: string, origin: string, found: Map<string, string>): string {
  const def = DEFINITION.exec(line);
  if (def) return def[1] + absolute(def[2], canonical, origin) + line.slice(def[0].length);
  return line
    .split(/(`+[^`]*`+)/)
    .map((part, i) => (i % 2 === 1 ? part : rewrite(part, canonical, origin, found)))
    .join('');
}

/**
 * A page as an agent reads it: the title, where it came from, then the page's own Markdown with the frontmatter and
 * heading anchors gone, containers and components left readable, and every address absolute. It ends with the links
 * the page makes, so a copied page carries its sources. A page with no link has no References section.
 */
export function agentMarkdown(input: CopyInput): Copy {
  const { origin, relativePath, title } = input;
  const canonical = canonicalOf(origin, relativePath);
  const found = new Map<string, string>();
  const out: string[] = [];
  let fence: string | null = null;
  let block: string | null = null;
  let leading = true;
  const source = input.body.replace(/\r\n?/g, '\n').replace(/^---\n[\s\S]*?\n---[ \t]*(?:\n|$)/, '');
  for (const line of source.split('\n')) {
    if (fence !== null) {
      out.push(line);
      const close = FENCE.exec(line)?.[1];
      if (close && close[0] === fence[0] && close.length >= fence.length && line.trim() === close) fence = null;
      continue;
    }
    if (block !== null) {
      if (new RegExp(`</${block}>`, 'i').test(line)) block = null;
      continue;
    }
    const open = FENCE.exec(line)?.[1];
    if (open) {
      fence = open;
      leading = false;
      out.push(line);
      continue;
    }
    const tag = /^<(script|style)\b/i.exec(line)?.[1];
    if (tag) {
      if (!new RegExp(`</${tag}>`, 'i').test(line)) block = tag;
      continue;
    }
    // The title is written above; the page's own first heading would repeat it.
    if (leading && /^# /.test(line)) {
      leading = false;
      continue;
    }
    if (line.trim() !== '') leading = false;
    const anchored = ANCHOR.exec(line);
    out.push(rewriteLine(anchored ? anchored[1] : line, canonical, origin, found));
  }
  const references = [...found].map(([url, text]) => ({ text, url }));
  const head = [`# ${title}`, '', `Source: ${canonical}`];
  if (input.published) head.push(`Published: ${input.published}`);
  const body = out.join('\n').replace(/^\n+/, '').replace(/\n{3,}/g, '\n\n').trimEnd();
  const tail = references.length
    ? ['', '## References', '', ...references.map((r) => `- [${r.text.replace(/[[\]]/g, '\\$&')}](${r.url})`)]
    : [];
  return { text: [...head, '', body, ...tail].join('\n') + '\n', references };
}

export interface LlmsEntry {
  title: string;
  url: string;
  description?: string;
}

export interface Llms {
  name: string;
  /** One paragraph, the home page's own description. */
  summary: string;
  /** Lines already stated on the site. */
  facts: string[];
  sections: Array<{ heading: string; entries: LlmsEntry[] }>;
}

const oneLine = (text: string): string => text.replace(/\s+/g, ' ').trim();

/** `/llms.txt` as llmstxt.org describes it: a title, a blockquote, some facts, then sections of links. */
export function llmsTxt(o: Llms): string {
  const lines = [`# ${o.name}`, '', `> ${oneLine(o.summary)}`, ''];
  if (o.facts.length) lines.push(...o.facts.map((f) => `- ${oneLine(f)}`), '');
  for (const s of o.sections) {
    if (s.entries.length === 0) continue;
    lines.push(`## ${s.heading}`, '');
    for (const e of s.entries) {
      lines.push(`- [${oneLine(e.title).replace(/[[\]]/g, '\\$&')}](${e.url})${e.description ? ': ' + oneLine(e.description) : ''}`);
    }
    lines.push('');
  }
  return lines.join('\n').trimEnd() + '\n';
}

/** `/llms-full.txt`: the heading and summary, then every copy in full, one after the other. */
export function llmsFull(name: string, summary: string, copies: string[]): string {
  return [`# ${name}`, '', `> ${oneLine(summary)}`, '', ...copies.flatMap((c) => ['---', '', c.trimEnd(), ''])].join('\n').trimEnd() + '\n';
}

/** The minimum release of each system, from the headings and `| Minimum | **x** |` rows of the supported-versions page. */
export function minimumVersions(markdown: string): Array<{ system: string; minimum: string }> {
  const out: Array<{ system: string; minimum: string }> = [];
  let system: string | null = null;
  for (const line of markdown.split('\n')) {
    const heading = /^## (.+?)\s*$/.exec(line);
    if (heading) system = heading[1];
    const row = /^\|\s*Minimum\s*\|\s*\*\*([^*]+)\*\*/.exec(line);
    if (row && system) {
      out.push({ system, minimum: row[1].trim() });
      system = null;
    }
  }
  return out;
}
