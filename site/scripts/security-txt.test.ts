import { test } from 'node:test';
import assert from 'node:assert/strict';
import { securityTxt, securityTxtProblems } from './security-txt.ts';

const now = new Date('2026-12-21T00:00:00Z');

test('security.txt names the contact, a future expiry and its canonical address', () => {
  const text = securityTxt(now, 'https://rahdar.dev/');
  assert.match(text, /^Contact: https:\/\/github\.com\/sudoitir\/rahdar\/security\/advisories\/new$/m);
  assert.match(text, /^Expires: 2027-06-19T00:00:00Z$/m);
  assert.match(text, /^Canonical: https:\/\/rahdar\.dev\/\.well-known\/security\.txt$/m);
  assert.deepEqual(securityTxtProblems(text, now), []);
});

test('an expired or incomplete security.txt is reported', () => {
  const old = securityTxt(new Date('2020-01-01T00:00:00Z'), 'https://rahdar.dev/');
  assert.deepEqual(securityTxtProblems(old, now), ['security.txt expired at 2020-06-29T00:00:00Z']);
  assert.deepEqual(securityTxtProblems('', now), [
    'security.txt has no Contact',
    'security.txt has no Expires',
    'security.txt has no Canonical',
  ]);
});
