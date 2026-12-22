/**
 * Capture the guide screenshot the README set (`readme-shots.ts`) does not cover, against a running Rahdar: the
 * configuration plan, which declares a change first and so needs a cluster nothing else photographs.
 *
 *   ADMIN_PASSWORD=… ADMIN_TOTP_SECRET=… npm --prefix web run shots      (or: just shots)
 *
 * Point it at whatever `just demo` left running. It signs in as a real operator
 * would (`session.ts`), waits for each view's own evidence of having loaded —
 * never a fixed sleep, which produces a screenshot of a skeleton often enough to
 * matter — and writes over `docs/img/config-plan.webp`.
 *
 * The viewport is fixed so the images crop identically on the guide pages, and
 * `deviceScaleFactor: 2` so they stay legible when a page scales them down.
 */
import { chromium } from '@playwright/test';
import { mkdir } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { BASE, password, signIn, streamLive } from './session.ts';

const HERE = dirname(fileURLToPath(import.meta.url));
const OUT = resolve(HERE, '../../docs/img');

password(); // fail before launching a browser if it is missing

/**
 * The double-submit CSRF token, read back out of the session's own cookie jar.
 * The browser sends it automatically; a request made through `page.request` has
 * to echo it by hand, exactly as `scripts/*.sh` do.
 */
async function xsrf(page: import('@playwright/test').Page): Promise<string> {
  const cookies = await page.context().cookies();
  return cookies.find((c) => c.name === 'XSRF-TOKEN')?.value ?? '';
}

async function main() {
  await mkdir(OUT, { recursive: true });
  const browser = await chromium.launch();
  const page = await browser.newPage({
    viewport: { width: 1440, height: 900 },
    deviceScaleFactor: 2,
    colorScheme: 'dark',
  });

  const clusterId = await signIn(page);

  const shots: Array<{
    file: string;
    path: string;
    width?: number;
    height?: number;
    /** Drives the view into the state worth photographing, before `ready`. */
    before?: () => Promise<unknown>;
    ready: () => Promise<unknown>;
    /**
     * Say so and move on rather than failing the run. The configuration shots
     * depend on the cluster's state — the first-run offer only exists before
     * anything is declared.
     */
    optional?: boolean;
  }> = [
    {
      file: 'config-plan.webp',
      path: `/clusters/${clusterId}/artemis/configuration`,
      height: 1200,
      // A declaration the brokers do not yet run, so the plan has something to
      // show. Declaring writes to Rahdar only, and the review drawer only plans:
      // no broker is touched by any of these captures, which is why there is no
      // post-apply shot here.
      before: async () => {
        const current = await page.request.get(`${BASE}/api/v1/clusters/${clusterId}/artemis/config`);
        const declaration = (await current.json()) as { revision: number; document: unknown };
        const document = declaration.document as {
          addressSettings: Array<{ match: string; values: Record<string, unknown> }>;
        };
        document.addressSettings = [
          ...document.addressSettings.filter((s) => s.match !== 'ORDERS.#'),
          { match: 'ORDERS.#', values: { addressFullMessagePolicy: 'DROP', maxSizeBytes: 52_428_800 } },
        ];
        await page.request.put(`${BASE}/api/v1/clusters/${clusterId}/artemis/config`, {
          headers: { 'X-XSRF-TOKEN': await xsrf(page) },
          data: {
            document: declaration.document,
            expectedRevision: declaration.revision === 0 ? null : declaration.revision,
            note: 'Drop order events above 50 MiB',
          },
        });
        await page.goto(`${BASE}/clusters/${clusterId}/artemis/configuration`);
        await page.getByRole('button', { name: 'Review & apply' }).click();
      },
      // The drawer plans as it opens; the step count is the plan having arrived.
      ready: () =>
        page
          .getByRole('dialog')
          .getByText(/ steps? · |Nothing to apply/)
          .first()
          .waitFor({ timeout: 30_000 }),
    },
  ];

  for (const shot of shots) {
    await page.setViewportSize({ width: shot.width ?? 1440, height: shot.height ?? 900 });
    await page.goto(`${BASE}${shot.path}`);
    try {
      await shot.before?.();
      await shot.ready();
    } catch (error) {
      if (!shot.optional) throw error;
      console.warn(`skipped ${shot.file}: the view is not in the state it photographs`);
      continue;
    }
    await streamLive(page, shot.file);
    // One more frame, so the entry transition is finished rather than halfway.
    await page.waitForTimeout(750);
    await page.screenshot({ path: resolve(OUT, shot.file), quality: 82 });
    console.log(`wrote docs/img/${shot.file}`);
  }

  await browser.close();
}

main().catch((error) => {
  console.error(error);
  process.exit(1);
});
