/**
 * Builds the site and checks what was built. With a scheduled post in the repository (`schedule.ts`) it does so twice:
 * first with every scheduled post, so a broken one fails in its pull request and not on its day, then as of today. The
 * site as of today comes last because it is what `dist/` must hold for the deploy.
 *
 * `--today-only` skips the first: the deploy uses it, so a post that is not out cannot hold back a release.
 */
import { spawnSync } from 'node:child_process';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { readPosts } from './schedule-files.ts';
import { scheduledPaths, todayFrom } from './schedule.ts';

const SITE = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const STEPS = [
  ['node_modules/vitepress/bin/vitepress.js', 'build', 'src'],
  ['--experimental-strip-types', 'scripts/check-built-origins.ts'],
  ['--experimental-strip-types', 'scripts/check-built-site.ts'],
];

// Read once and handed to every step: a build that runs past midnight stays one day's site.
const today = todayFrom(process.env);
const scheduled = scheduledPaths(readPosts(resolve(SITE, 'src')), today);
const days = scheduled.length && !process.argv.includes('--today-only') ? ['all', today] : [today];

if (scheduled.length) console.log(`not out on ${today}:\n  ${scheduled.join('\n  ')}`);
for (const day of days) {
  console.log(day === 'all' ? '\nbuilding with every scheduled post' : `\nbuilding as of ${day}`);
  for (const step of STEPS) {
    const { status, error } = spawnSync(process.execPath, step, { cwd: SITE, stdio: 'inherit', env: { ...process.env, SITE_TODAY: day } });
    if (error) throw error;
    if (status !== 0) process.exit(status ?? 1);
  }
}
