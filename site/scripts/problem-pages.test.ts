import assert from 'node:assert/strict';
import { test } from 'node:test';
import { parseCatalogue, renderProblemPages, statusLabel } from './problem-pages.ts';

const catalogue = {
  schema: 1,
  types: [
    { slug: 'stale-preview', title: 'The preview is stale', statuses: [412], description: 'What the preview showed changed. Preview again.', module: 'kernel.core' },
    { slug: 'bad-request', title: 'Bad request', statuses: [400, 401, 402, 403, 404, 405, 406, 407, 408], description: 'Any <client> error {{x}}.', module: 'kernel.core' },
    { slug: 'sql-syntax', title: 'Syntax error', statuses: [400], description: 'The statement does not parse.', module: 'feature.sql' },
  ],
};

test('parseCatalogue refuses a missing, wrong or duplicated catalogue', () => {
  assert.ok(parseCatalogue(JSON.stringify(catalogue)).types.length === 3);
  assert.throws(() => parseCatalogue('{"schema":2,"types":[]}'), /schema: 1/);
  assert.throws(() => parseCatalogue(JSON.stringify({ schema: 1, types: [catalogue.types[0], catalogue.types[0]] })), /repeated slug/);
  assert.throws(() => parseCatalogue(JSON.stringify({ schema: 1, types: [{ ...catalogue.types[0], description: '' }] })), /needs a title/);
});

test('a status list of a whole class reads as one', () => {
  assert.equal(statusLabel([412]), '412');
  assert.equal(statusLabel([409, 400]), '400, 409');
  assert.equal(statusLabel(catalogue.types[1].statuses), 'any 4xx');
});

test('every type gets a page at its slug and the index lists them by area', () => {
  const pages = renderProblemPages(parseCatalogue(JSON.stringify(catalogue)), 'https://rahdar.dev/');
  assert.deepEqual(Object.keys(pages).sort(), ['bad-request.md', 'index.md', 'sql-syntax.md', 'stale-preview.md']);
  assert.match(pages['index.md'], /seoTitle: "Rahdar API problem types/);
  assert.match(pages['index.md'], /## SQL console/);
  assert.match(pages['index.md'], /\| \[`stale-preview`\]\(stale-preview\) \| 412 \|/);
  assert.match(pages['stale-preview.md'], /^title: "stale-preview: The preview is stale"/m);
  assert.match(pages['stale-preview.md'], /Type URI: `https:\/\/rahdar.dev\/problems\/stale-preview`/);
});

test('prose that Vue would read as markup is escaped', () => {
  const pages = renderProblemPages(parseCatalogue(JSON.stringify(catalogue)), 'https://rahdar.dev/');
  const body = pages['bad-request.md'].split('---\n').slice(2).join('---\n');
  assert.doesNotMatch(body, /<client>|\{\{/);
  assert.match(body, /&lt;client>/);
});
