/**
 * The decision records the site has published (ADR-0309). Every push to main is deployed, so what main has ever held in
 * `docs/adr/` is what was published, and main's own history is the list: nobody has to keep one up to date.
 */
import { execFileSync } from 'node:child_process';

/** The record names in `git log --name-only` output, without the template and the index, which are not records. */
export function recordNames(log: string): string[] {
  const names = [...log.matchAll(/^docs\/adr\/(\d{4}-[^/\n]+)\.md$/gm)].map((m) => m[1]);
  return [...new Set(names)].sort();
}

/**
 * Every record main has held, up to where this checkout left it: a record main gained since then is not missing here.
 * Only main's own steps count (`--first-parent`), so a number a branch gave up before its merge is not in the list.
 */
export function publishedRecords(repo: string): string[] {
  const git = (...args: string[]): string =>
    execFileSync('git', args, { cwd: repo, maxBuffer: 64 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'] }).toString();
  if (git('rev-parse', '--is-shallow-repository').trim() === 'true') {
    throw new Error('the published decision records are read from the history of main: check out with fetch-depth 0');
  }
  let main = 'origin/main';
  try {
    git('rev-parse', '--verify', '--quiet', main);
  } catch {
    main = 'HEAD';
  }
  const ahead = git('rev-list', '--first-parent', main, '^HEAD').trim().split('\n').filter(Boolean);
  const from = ahead.length ? `${ahead[ahead.length - 1]}^1` : main;
  return recordNames(git('log', '--first-parent', '-m', '--no-renames', '--diff-filter=A', '--name-only', '--format=', from, '--', 'docs/adr'));
}
