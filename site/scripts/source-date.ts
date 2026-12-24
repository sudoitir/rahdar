/**
 * When the source of a generated page last changed. VitePress reads a page's date from its own git history, and a
 * generated page has none, so the date goes into its frontmatter: the sitemap's `lastmod` and the page's footer use it.
 */
import { execFileSync } from 'node:child_process';

/** The commit time of a tracked file, or undefined for one git does not know. */
export function gitDate(repo: string, path: string): Date | undefined {
  const out = execFileSync('git', ['log', '-1', '--format=%cI', '--', path], { cwd: repo }).toString().trim();
  return out ? new Date(out) : undefined;
}

export function newest(...dates: Array<Date | undefined>): Date | undefined {
  const known = dates.filter((d): d is Date => d !== undefined && !Number.isNaN(+d));
  return known.length ? new Date(Math.max(...known.map(Number))) : undefined;
}

/** `text` with `lastUpdated` set in its frontmatter; unquoted, because VitePress wants a YAML date. */
export function withLastUpdated(text: string, date: Date | undefined): string {
  if (!date) return text;
  if (!text.startsWith('---\n')) throw new Error('a page with a date needs frontmatter');
  const end = text.indexOf('\n---\n', 3);
  const head = text.slice(4, end + 1).replace(/^lastUpdated:.*\n/m, '');
  return `---\n${head}lastUpdated: ${date.toISOString()}${text.slice(end)}`;
}
