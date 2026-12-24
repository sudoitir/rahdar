/**
 * The built site's references, heads, sitemap, feeds and data files (ADR-0259). Rules are in `built-site.ts`.
 * Runs after `vitepress build`, so it gates both the pull request's `site` job and the Pages deploy.
 */
import { readFileSync, readdirSync, statSync } from 'node:fs';
import { dirname, join, relative, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { ORIGIN } from '../src/.vitepress/brand.ts';
import { checkBuiltSite } from './built-site.ts';
import { PAGE_MOVES } from './page-moves.ts';
import { readPosts } from './schedule-files.ts';
import { scheduledPaths, todayFrom } from './schedule.ts';
import { parseCatalogue } from './problem-pages.ts';
import { publishedRecords } from './published-records.ts';
import { securityTxtProblems } from './security-txt.ts';

const HERE = dirname(fileURLToPath(import.meta.url));
const DIST = resolve(HERE, '../src/.vitepress/dist');

function walk(dir: string, out: string[] = []): string[] {
  for (const name of readdirSync(dir)) {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) walk(path, out);
    else out.push(relative(DIST, path).split('\\').join('/'));
  }
  return out;
}

const files = new Set(walk(DIST));
const catalogue = parseCatalogue(readFileSync(resolve(HERE, '../../docs/problems.json'), 'utf8'));
const scheduled = scheduledPaths(readPosts(resolve(HERE, '../src')), todayFrom(process.env));
const problems = checkBuiltSite(
  { files, read: (path) => readFileSync(join(DIST, path), 'utf8') },
  {
    origin: ORIGIN,
    problemSlugs: catalogue.types.map((t) => t.slug),
    requireReleases: Boolean(process.env.CI),
    requireLastmod: Boolean(process.env.CI),
    moves: PAGE_MOVES,
    publishedRecords: publishedRecords(resolve(HERE, '../..')),
    scheduled,
  },
);

const securityTxt = '.well-known/security.txt';
if (files.has(securityTxt)) problems.push(...securityTxtProblems(readFileSync(join(DIST, securityTxt), 'utf8'), new Date()));
else problems.push(`${securityTxt} is missing`);

if (problems.length) {
  console.error(`check-built-site failed (${problems.length}):\n  ` + problems.join('\n  '));
  process.exit(1);
}
console.log(`check-built-site: ${[...files].filter((f) => f.endsWith('.html')).length} pages, all references, heads and indexing rules hold`);
