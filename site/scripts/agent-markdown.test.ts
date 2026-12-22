import assert from 'node:assert/strict';
import { test } from 'node:test';
import { agentMarkdown, hasMarkdownCopy, llmsFull, llmsTxt, minimumVersions, pagePath } from './agent-markdown.ts';

const ORIGIN = 'https://rahdar.dev/';
const NOINDEX = /^(?:reference\/adr\/(?!index\.md$)[^/]+\.md)$/;

const copy = (body: string, relativePath = 'guide/kafka.md', published?: string) =>
  agentMarkdown({ origin: ORIGIN, relativePath, title: 'Apache Kafka', published, body });

test('a copy is the title, the source and the body', () => {
  const { text } = copy('# Apache Kafka\n\nHello.\n');
  assert.equal(text, '# Apache Kafka\n\nSource: https://rahdar.dev/guide/kafka\n\nHello.\n');
});

test('a post also says when it was published', () => {
  const { text } = copy('Body\n', 'fa/blog/x.md', '2026-12-21');
  assert.match(text, /^# Apache Kafka\n\nSource: https:\/\/rahdar\.dev\/fa\/blog\/x\nPublished: 2026-12-21\n\nBody/);
});

test('an index page is the address with a slash', () => {
  assert.equal(pagePath('guide/index.md'), '/guide/');
  assert.match(copy('x', 'guide/index.md').text, /Source: https:\/\/rahdar\.dev\/guide\/\n/);
});

test('heading anchors go, in prose only', () => {
  const { text } = copy('## Lag {#lag}\n\n```\n## Keep {#keep}\n```\n');
  assert.ok(text.includes('## Lag\n'));
  assert.ok(!text.includes('{#lag}'));
  assert.ok(text.includes('## Keep {#keep}'));
});

test('root-relative links and images become absolute, and code is left alone', () => {
  const { text } = copy('See [Quickstart](/guide/quickstart#register) and ![shot](/blog/a.webp) and `[x](/y)`.\n\n```md\n[z](/z)\n```\n');
  assert.ok(text.includes('[Quickstart](https://rahdar.dev/guide/quickstart#register)'));
  assert.ok(text.includes('![shot](https://rahdar.dev/blog/a.webp)'));
  assert.ok(text.includes('`[x](/y)`'));
  assert.ok(text.includes('[z](/z)'));
});

test('a relative link and a page-local anchor resolve against the page', () => {
  const { text } = copy('[a](./quickstart.md) [b](../blog/x.md) [c](#top)\n');
  assert.ok(text.includes('[a](https://rahdar.dev/guide/quickstart)'));
  assert.ok(text.includes('[b](https://rahdar.dev/blog/x)'));
  assert.ok(text.includes('[c](https://rahdar.dev/guide/kafka#top)'));
});

test('HTML addresses and reference definitions become absolute', () => {
  const { text } = copy('<a href="/guide/mcp">m</a>\n\n[ref]: /guide/api\n');
  assert.ok(text.includes('href="https://rahdar.dev/guide/mcp"'));
  assert.ok(text.includes('[ref]: https://rahdar.dev/guide/api'));
});

test('containers and components stay readable, script blocks go', () => {
  const { text } = copy('<script setup>\nimport x from "y"\n</script>\n\n::: tip\nNote\n:::\n\n<UpgradeRelease />\n');
  assert.ok(!text.includes('import x'));
  assert.ok(text.includes('::: tip\nNote\n:::'));
  assert.ok(text.includes('<UpgradeRelease />'));
});

test('References lists each distinct absolute link once, with its text', () => {
  const { text, references } = copy(
    '[**Quickstart**](/guide/quickstart) [again](/guide/quickstart) [KIP](https://example.org/kip-896) ![i](/a.png) [self](#x) [mail](mailto:a@b.c)\n',
  );
  assert.deepEqual(references, [
    { text: 'Quickstart', url: 'https://rahdar.dev/guide/quickstart' },
    { text: 'KIP', url: 'https://example.org/kip-896' },
  ]);
  assert.ok(text.endsWith('## References\n\n- [Quickstart](https://rahdar.dev/guide/quickstart)\n- [KIP](https://example.org/kip-896)\n'));
});

test('a page with no link has no References section', () => {
  assert.ok(!copy('Plain.\n').text.includes('## References'));
});

test('a copy is for indexable prose pages only', () => {
  assert.ok(hasMarkdownCopy('guide/kafka.md', NOINDEX));
  assert.ok(hasMarkdownCopy('fa/blog/x.md', NOINDEX));
  assert.ok(hasMarkdownCopy('guide/index.md', NOINDEX));
  assert.ok(!hasMarkdownCopy('index.md', NOINDEX));
  assert.ok(!hasMarkdownCopy('zh/index.md', NOINDEX));
  assert.ok(!hasMarkdownCopy('blog/index.md', NOINDEX));
  assert.ok(!hasMarkdownCopy('fa/blog/index.md', NOINDEX));
  assert.ok(!hasMarkdownCopy('reference/adr/0001-x.md', NOINDEX));
  assert.ok(!hasMarkdownCopy('guide/kafka.md', NOINDEX, 'product'));
});

test('llms.txt is a title, a quote, facts and sections of links', () => {
  const text = llmsTxt({
    name: 'Rahdar',
    summary: 'One console.\n',
    facts: ['Licence: Apache-2.0'],
    sections: [
      { heading: 'Guide', entries: [{ title: 'Kafka [x]', url: 'https://rahdar.dev/guide/kafka.md', description: 'About  Kafka.' }] },
      { heading: 'Empty', entries: [] },
    ],
  });
  assert.equal(
    text,
    '# Rahdar\n\n> One console.\n\n- Licence: Apache-2.0\n\n## Guide\n\n- [Kafka \\[x\\]](https://rahdar.dev/guide/kafka.md): About Kafka.\n',
  );
});

test('llms-full.txt joins the copies', () => {
  const text = llmsFull('Rahdar', 'S', ['# A\n', '# B\n']);
  assert.equal(text, '# Rahdar\n\n> S\n\n---\n\n# A\n\n---\n\n# B\n');
});

test('minimumVersions reads each system\'s minimum release', () => {
  const md = '## Apache Kafka\n\n| | Kafka release |\n| --- | --- |\n| Minimum | **2.1** |\n\n## RabbitMQ\n\n| Minimum | **3.13** | x |\n';
  assert.deepEqual(minimumVersions(md), [
    { system: 'Apache Kafka', minimum: '2.1' },
    { system: 'RabbitMQ', minimum: '3.13' },
  ]);
});

test('the frontmatter is dropped, and only at the start', () => {
  const { text } = copy('---\ntitle: x\n---\n\n# Apache Kafka\n\nBody\n\n---\n\nAfter a rule\n');
  assert.ok(!text.includes('title: x'));
  assert.ok(text.includes('Body\n\n---\n\nAfter a rule'));
});

test('a link to an index page names the directory', () => {
  const { text } = copy('[t](index) [u](./index.md) [v](/guide/index)\n');
  assert.equal(text.split('## References')[0].match(/https:\/\/rahdar\.dev\/guide\/\)/g)?.length, 3);
});
