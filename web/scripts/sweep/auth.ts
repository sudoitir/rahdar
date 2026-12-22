/**
 * Sign in once per account and save the browser session, so the sweep never signs in again.
 *
 *   RAHDAR=… ADMIN_PASSWORD=… ADMIN_TOTP_SECRET=… QA_USER_PASSWORD=… \
 *     node --experimental-strip-types web/scripts/sweep/auth.ts        (`just qa-up` runs it)
 *
 * One sign-in per account, not one per capture: a second factor Rahdar has seen is refused as a replay
 * (ADR-0143), and repeated sign-ins would come close to the lockout (ADR-0144). The state goes to
 * `web/.sweep/auth/<account>.json`: `admin` for everything, `reader` (the read-only account that
 * `scripts/qa-seed.sh` creates) for the permission-denied captures, `one` (granted one cluster of the
 * estate, from the same script) for the captures of an estate larger than its viewer may see, and `requester` (which
 * `approval-provider/install.sh` creates) for the held-request captures. Name accounts as arguments to sign in
 * only those, as `install.sh` does with `requester`.
 */
import { chromium } from '@playwright/test';
import { mkdir } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { ACCOUNTS } from '../estate.ts';
import { USER, login } from '../session.ts';

const OUT = resolve(dirname(fileURLToPath(import.meta.url)), '../../.sweep/auth');

const need = (name: string): string => {
  const value = process.env[name];
  if (!value) {
    console.error(`set ${name}`);
    process.exit(1);
  }
  return value;
};

const wanted = process.argv.slice(2);
const all = [
  { name: 'admin', user: USER, password: () => need('ADMIN_PASSWORD'), secret: () => need('ADMIN_TOTP_SECRET') },
  { name: 'reader', user: ACCOUNTS.reader, password: () => need('QA_USER_PASSWORD'), secret: () => undefined },
  { name: 'one', user: ACCOUNTS.oneCluster, password: () => need('QA_USER_PASSWORD'), secret: () => undefined },
  { name: 'requester', user: ACCOUNTS.requester, password: () => need('REQUESTER_PASSWORD'), secret: () => undefined },
];
const accounts = wanted.length ? all.filter((a) => wanted.includes(a.name)) : all.filter((a) => a.name !== 'requester');

await mkdir(OUT, { recursive: true });
const browser = await chromium.launch();
for (const { name, user, password, secret } of accounts) {
  const context = await browser.newContext();
  await login(await context.newPage(), user, password(), secret());
  await context.storageState({ path: resolve(OUT, `${name}.json`) });
  await context.close();
  console.log(`saved ${name} (${user}) to web/.sweep/auth/${name}.json`);
}
await browser.close();
