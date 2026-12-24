import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { mkdirSync, mkdtempSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { PAGE_MOVES, moveFile } from './page-moves.ts';
import { publishedRecords, recordNames } from './published-records.ts';

test('an address is written to the file GitHub Pages serves for it', () => {
  assert.equal(moveFile('/reference/'), 'reference/index.html');
  assert.equal(moveFile('/reference/adr/0001-x'), 'reference/adr/0001-x.html');
});

test('every move is from one address of this site to another', () => {
  for (const [from, to] of Object.entries(PAGE_MOVES)) {
    assert.match(from, /^\/[a-z0-9]/);
    assert.match(to, /^\/[a-z0-9]/);
    assert.notEqual(from, to);
  }
});

test('the published records are read from a git log, once each, without the template and the index', () => {
  const log = 'docs/adr/0002-b.md\n\ndocs/adr/0001-a.md\ndocs/adr/000-template.md\ndocs/adr/README.md\ndocs/adr/0001-a.md\ndocs/img/0003-c.md\n';
  assert.deepEqual(recordNames(log), ['0001-a', '0002-b']);
});

test('a record renamed on main was published, a number a branch gave up before its merge was not', () => {
  const repo = mkdtempSync(join(tmpdir(), 'records-'));
  const git = (...args: string[]) =>
    execFileSync('git', ['-c', 'user.name=t', '-c', 'user.email=t@example.com', '-c', 'commit.gpgsign=false', ...args], { cwd: repo, stdio: 'pipe' });
  const commit = () => {
    git('add', '-A');
    git('commit', '-qm', 'x');
  };
  const at = (name: string) => join(repo, 'docs/adr', name + '.md');
  try {
    git('init', '-q', '-b', 'main');
    mkdirSync(join(repo, 'docs/adr'), { recursive: true });
    writeFileSync(at('0001-a'), 'a');
    commit();
    git('checkout', '-qb', 'branch');
    writeFileSync(at('0002-b'), 'b');
    commit();
    renameSync(at('0002-b'), at('0003-b'));
    commit();
    git('checkout', '-q', 'main');
    git('merge', '-q', '--no-ff', '--no-edit', 'branch');
    renameSync(at('0001-a'), at('0004-a'));
    commit();
    assert.deepEqual(publishedRecords(repo), ['0001-a', '0003-b', '0004-a']);
    // A checkout that main has moved on from is not asked for the records it cannot have.
    git('update-ref', 'refs/remotes/origin/main', 'main');
    git('checkout', '-q', '-B', 'behind', 'main~1');
    assert.deepEqual(publishedRecords(repo), ['0001-a', '0003-b']);
  } finally {
    rmSync(repo, { recursive: true, force: true });
  }
});
