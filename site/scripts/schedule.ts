/**
 * Which blog posts are out. A post whose frontmatter `date` is after today is scheduled: it is in the repository, and
 * no page, list, feed, sitemap or Markdown copy of the site knows it until its day. The daily run of `pages.yml` then
 * publishes it without a commit. Pure: dates and text in, answers out; `schedule-files.ts` reads the posts.
 *
 * Today is the UTC day. `SITE_TODAY` replaces it: a day (`2026-12-29`) builds the site as of that day, `all` builds it
 * with every scheduled post.
 */

/** A UTC day, `2026-12-29`, or `all`, on which every post is out. Days compare as text. */
export type Today = string;

const DAY = /^\d{4}-\d{2}-\d{2}$/;

/** `2026-02-30` has the shape of a day and is none. */
function isDay(text: string): boolean {
  if (!DAY.test(text)) return false;
  const date = new Date(`${text}T00:00:00Z`);
  return !Number.isNaN(+date) && date.toISOString().slice(0, 10) === text;
}

export function todayFrom(env: Record<string, string | undefined>, now: Date = new Date()): Today {
  const set = env.SITE_TODAY?.trim();
  if (!set) return now.toISOString().slice(0, 10);
  if (set !== 'all' && !isDay(set)) throw new Error(`SITE_TODAY is "${set}"; it takes a day such as 2026-12-29, or "all"`);
  return set;
}

/**
 * The day of a `date`, as text or as the Date that YAML makes of it (midnight UTC). Anything else is an error, never a
 * guess: a date nobody can read must not publish a post early.
 */
export function dayOf(date: unknown): string {
  const day = date instanceof Date && !Number.isNaN(+date) ? date.toISOString().slice(0, 10) : String(date ?? '').trim();
  if (!isDay(day)) throw new Error(`date is "${day}", not a day such as 2026-12-29`);
  return day;
}

export const isScheduled = (date: unknown, today: Today): boolean => {
  const day = dayOf(date);
  return today !== 'all' && day > today;
};

export interface Post {
  /** The source path under `src/`: `fa/blog/x.md`. */
  path: string;
  text: string;
}

const slugOf = (path: string): string => path.replace(/^.*\//, '').replace(/\.md$/, '');
const languageOf = (path: string): string => /^(fa|zh)\//.exec(path)?.[1] ?? 'en';

/** The `date` line of the frontmatter, without quotes or a comment. */
export function dateLine(text: string): string | undefined {
  const fm = /^---\r?\n([\s\S]*?)\r?\n---/.exec(text)?.[1] ?? '';
  return /^date:[ \t]*(.*?)[ \t]*(?:[ \t]#.*)?$/m.exec(fm)?.[1].replace(/^(["'])(.*)\1$/, '$2');
}

/** The source paths of the posts that are not out yet. */
export function scheduledPaths(posts: Post[], today: Today): string[] {
  return posts
    .filter((p) => {
      try {
        return isScheduled(dateLine(p.text), today);
      } catch (error) {
        throw new Error(`${p.path}: ${(error as Error).message}`);
      }
    })
    .map((p) => p.path);
}

/**
 * What would go wrong on a day no build looks at. The build as of today leaves out two scheduled posts and the build
 * with every post has both, so neither sees that the first links to the second for a week. A post that is out on `today`
 * may be linked from anywhere, older posts included.
 */
export function scheduleProblems(posts: Post[], today: Today): string[] {
  const problems: string[] = [];
  const dated = posts.flatMap((p) => {
    try {
      return [{ ...p, slug: slugOf(p.path), language: languageOf(p.path), day: dayOf(dateLine(p.text)) }];
    } catch (error) {
      problems.push(`${p.path}: ${(error as Error).message}`);
      return [];
    }
  });
  const english = new Map(dated.filter((p) => p.language === 'en').map((p) => [p.slug, p]));
  for (const p of dated) {
    const en = english.get(p.slug);
    if (en && en.day !== p.day) problems.push(`${p.path}: date is ${p.day}, the English post says ${en.day}; the languages come out together`);
    for (const later of english.values()) {
      if (later.day <= p.day || !isScheduled(later.day, today)) continue;
      const link = new RegExp(`(?:/blog/|\\]\\(<?(?:\\./)?|\\]:\\s*(?:\\./)?|href=["'](?:\\./)?)${later.slug}(?![\\w/-])`);
      if (link.test(p.text)) problems.push(`${p.path}: links to ${later.slug}, which is out on ${later.day}, after this post (${p.day})`);
    }
  }
  return problems;
}

/** Git may have last touched a post before its day; it was not on the site then, so it was not modified before it. */
export const notBefore = (modified: number, date: unknown): number => Math.max(modified, +new Date(`${dayOf(date)}T00:00:00Z`));
