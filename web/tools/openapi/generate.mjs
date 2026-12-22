// Writes the API's TypeScript types from web/openapi.json.
//   node tools/openapi/generate.mjs <output.d.ts>
// openapi-typescript is no longer developed and runs on TypeScript 5 only, so it has a package of its own here and the
// console's TypeScript moves without it. The folder installs itself from its lockfile the first time, and again when
// the lockfile changes; the console's build does not need it, because the generated file is committed.
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const web = join(here, '..', '..');
if (!process.argv[2]) {
  console.error('usage: node tools/openapi/generate.mjs <output.d.ts>');
  process.exit(2);
}
const output = resolve(process.argv[2]);

const lock = readFileSync(join(here, 'package-lock.json'), 'utf8');
const stamp = join(here, 'node_modules', '.installed-lock');
if (!existsSync(stamp) || readFileSync(stamp, 'utf8') !== lock) {
  execFileSync('npm', ['ci', '--no-audit', '--no-fund'], { cwd: here, stdio: 'inherit' });
  writeFileSync(stamp, lock);
}
execFileSync(
  process.execPath,
  [join(here, 'node_modules/openapi-typescript/bin/cli.js'), 'openapi.json', '-o', output],
  {
    cwd: web,
    stdio: 'inherit',
  },
);
