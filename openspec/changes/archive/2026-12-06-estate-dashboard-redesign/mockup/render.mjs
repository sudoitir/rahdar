// Renders the mockup with Playwright. Run: node render.mjs
import { existsSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
// The repository's own web/node_modules, or PLAYWRIGHT_ENTRY pointing at another Playwright install.
const candidates = [
  resolve(here, '../../../../web/node_modules/playwright/index.mjs'),
  resolve(here, '../../../../web/node_modules/@playwright/test/index.mjs'),
  process.env.PLAYWRIGHT_ENTRY,
].filter(Boolean);
const entry = candidates.find((p) => existsSync(p));
if (!entry) throw new Error('no playwright found in ' + candidates.join(', '));
const { chromium } = await import(pathToFileURL(entry).href);

const only = process.argv[2];
const sizes = { 1920: [1920, 1080], 1440: [1440, 900], 1280: [1280, 800], 1024: [1024, 768] };
const jobs = [];
for (const w of [1920, 1440, 1280]) for (const scheme of ['dark', 'light']) jobs.push([w, scheme, 'healthy']);
jobs.push([1440, 'dark', 'mixed'], [1440, 'light', 'mixed'], [1920, 'dark', 'large']);
// Extra: a tablet-ish width must not break, and the about popover.
jobs.push([1024, 'dark', 'mixed'], [1440, 'dark', 'mixed', 'about=attention', 'about'], [1440, 'dark', 'mixed', 'view=table', 'table']);

const browser = await chromium.launch();
for (const [w, scheme, estate, extra, tag] of jobs) {
  const name = w + '-' + scheme + '-' + estate + (tag ? '-' + tag : '');
  if (only && !name.includes(only)) continue;
  const page = await browser.newPage({ viewport: { width: sizes[w][0], height: sizes[w][1] } });
  await page.goto(pathToFileURL(resolve(here, 'index.html')).href + '?scheme=' + scheme + '&estate=' + estate + (extra ? '&' + extra : ''));
  await page.waitForFunction('window.__ready === true');
  await page.waitForTimeout(150);
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);
  await page.screenshot({ path: resolve(here, 'shots', name + '.png'), fullPage: true });
  console.log(name, overflow > 0 ? 'HORIZONTAL OVERFLOW ' + overflow : 'ok');
  await page.close();
}
await browser.close();
