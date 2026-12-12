/** The cases ADR-0255 promises, run by `npm run build` before the site is built. */
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { foreignOrigins, frontmatterRefusals, originProblems } from './post-origins.ts';

const ALLOWED = [/rahdar\.dev/, /github\.com\/sudoitir/];
const refused = (md: string) => foreignOrigins(md, ALLOWED);

test('an ordinary outbound text link passes', () => {
  assert.deepEqual(refused('See [the RabbitMQ guide](https://www.rabbitmq.com/docs/management).'), []);
});

test('a URL inside inline or fenced code passes', () => {
  assert.deepEqual(refused('Run `curl https://rahdar.example.com/mcp`.'), []);
  assert.deepEqual(refused('~~~bash\ncurl http://rabbit1:15672/api/overview\n~~~\n'), []);
});

const refusals = (md: string) => originProblems(md, ALLOWED);

test('an inline event handler fails, in any case', () => {
  const evil = "this.src='https:/'+'/cdn.evil.example/p.png'";
  assert.match(refusals('<img src="data:,x" alt="" onerror="' + evil + '">').join(), /event handler attribute onerror/);
  assert.match(refusals('<IMG SRC="data:,x" ONERROR="' + evil + '">').join(), /event handler attribute ONERROR/);
  assert.match(refusals('<p onclick=x>y</p>').join(), /event handler attribute onclick/);
});

test('a javascript:, vbscript: or data:text/html URL fails in an attribute or a Markdown link', () => {
  assert.match(refusals('<a href="javascript:alert(1)">x</a>').join(), /script URL in href/);
  assert.match(refusals('<a href="&#x6A;ava\tscript:alert(1)">x</a>').join(), /script URL in href/);
  assert.match(refusals('<iframe src="data:text/html,x"></iframe>').join(), /script URL in src/);
  assert.match(refusals('[x](javascript:alert(1))').join(), /script URL in a Markdown link/);
  assert.match(refusals('[x]: vbscript:x').join(), /script URL in a Markdown link/);
  assert.deepEqual(refusals('[x](https://example.org/)'), []);
});

test('{{ is refused in prose, in inline code and between the fence lines of an HTML block', () => {
  assert.match(refusals('x {{ 1+1 }} y').join(), /interpolation/);
  assert.match(refusals('x `{{ 1+1 }}` y').join(), /interpolation/);
  assert.match(refusals('<div>\n```\n{{ 1+1 }}\n```\n</div>').join(), /interpolation/);
  assert.match(refusals('```\n{{ 1+1 }}\n```\n').join(), /interpolation/);
});

test('a Markdown image from another origin fails', () => {
  assert.deepEqual(refused('![x](https://cdn.example.com/x.png)'), ['https://cdn.example.com/x.png']);
});

test('an image inside link text fails, even when the link itself is allowed', () => {
  assert.deepEqual(refused('[![CI](https://img.shields.io/x.svg)](https://github.com/sudoitir/rahdar)'), [
    'https://img.shields.io/x.svg',
  ]);
});

test('raw HTML inside link text fails, and the link is no longer a plain link', () => {
  assert.deepEqual(refused('[<img src="https://cdn.evil.example/p.png">](https://example.org/)'), [
    'https://cdn.evil.example/p.png',
    'https://example.org/',
  ]);
});

test('raw HTML with backticks inside an attribute fails', () => {
  assert.deepEqual(refused('<img alt="`" src="https://cdn.evil.example/p.png" title="`">'), [
    'https://cdn.evil.example/p.png',
  ]);
});

test('raw HTML in an HTML block that contains fence lines fails', () => {
  const md = '<div>\n\n~~~\n<img src="https://cdn.evil.example/p.png">\n~~~\n\n</div>\n';
  assert.deepEqual(refused(md), ['https://cdn.evil.example/p.png']);
});

test('srcset, a protocol-relative URL and a script fail', () => {
  assert.deepEqual(refused('<img srcset="//cdn.example.com/a.png 2x">'), ['https://cdn.example.com/a.png']);
  assert.deepEqual(refused('<script src="https://evil.example/x.js"></script>'), ['https://evil.example/x.js']);
});

test('an autolink and a bare URL fail', () => {
  assert.deepEqual(refused('<https://example.org/a> and https://example.org/b'), [
    'https://example.org/a',
    'https://example.org/b',
  ]);
});

test('an allowed origin passes in an image and in HTML', () => {
  assert.deepEqual(refused('![ok](https://rahdar.dev/x.webp) <img src="https://rahdar.dev/y.webp">'), []);
});

test('a > inside a quoted attribute does not hide the URL behind inline-code backticks', () => {
  const evil = 'https://cdn.evil.example/p.png';
  assert.deepEqual(refused('<svg><image title="`>" href="' + evil + '" x="`"/></svg>'), [evil]);
  assert.deepEqual(refused('<img title="`>" src="' + evil + '" x="`">'), [evil]);
  assert.notDeepEqual(originProblems('<div title="`>" style="background-image:url(' + evil + ')" x="`"></div>', ALLOWED), []);
});

test('a Vue binding, directive, interpolation or component is refused', () => {
  const problems = (md: string) => originProblems(md, ALLOWED);
  const built = ":src=\"'https:/'+'/cdn.evil.example/e.png'\"";
  assert.deepEqual(problems('<ClientOnly><img ' + built + ' alt="e"></ClientOnly>'), [
    'component tag <ClientOnly> is not allowed in a post',
    'Vue binding or directive :src is not allowed in a post',
  ]);
  assert.deepEqual(problems('<img ' + built + '>'), ['Vue binding or directive :src is not allowed in a post']);
  assert.deepEqual(problems('<button @click="x()">a</button>'), ['Vue binding or directive @click is not allowed in a post']);
  assert.deepEqual(problems('<p v-html="x"></p>'), ['Vue binding or directive v-html is not allowed in a post']);
  assert.deepEqual(problems('<p v-bind:title="x"></p>'), ['Vue binding or directive v-bind:title is not allowed in a post']);
  assert.deepEqual(problems('<template #a>x</template>'), [
    'component tag <template> is not allowed in a post',
    'Vue binding or directive #a is not allowed in a post',
  ]);
  assert.deepEqual(problems('<component is="img" src="/a.png"/>'), ['component tag <component> is not allowed in a post']);
  assert.deepEqual(problems('Total: {{ 1 + 1 }}'), ['{{ }} interpolation is not allowed in a post']);
  assert.deepEqual(problems('Use `{{ x }}` here.\n\n~~~\n{{ y }}\n~~~\n'), ['{{ }} interpolation is not allowed in a post']);
  assert.deepEqual(problems('~~~xml\n<address-setting match="orders.#"></address-setting>\n~~~\n'), []);
});

test(':style with image-set() and any attribute ending in style are refused', () => {
  const problems = (md: string) => originProblems(md, ALLOWED);
  const set = '<div :style="\'background-image:image-set(&quot;https:/\'+\'/cdn.evil.example/f.png&quot; 1x)\'">f</div>';
  assert.ok(problems(set).includes('Vue binding or directive :style is not allowed in a post'));
  assert.deepEqual(problems('<p v-bind:style="x"></p>').sort(), [
    'Vue binding or directive v-bind:style is not allowed in a post',
  ]);
  assert.deepEqual(problems('<p data-STYLE="x"></p>'), ['style attribute is not allowed in a post']);
});

test('a script element, a style element and a style attribute are refused', () => {
  const problems = (md: string) => originProblems(md, ALLOWED);
  assert.deepEqual(problems('<script setup>\nfetch(`https://evil.example/x.js`)\n</script>'), [
    '<script> element is not allowed in a post',
  ]);
  assert.deepEqual(problems('<style>p{color:red}</style>'), ['<style> element is not allowed in a post']);
  assert.deepEqual(problems('<p style="color:red">x</p>'), ['style attribute is not allowed in a post']);
  assert.deepEqual(problems('<p title="style=x">fine</p> and [a](https://example.org/)'), []);
});

test('frontmatter that VitePress turns into markup fails: head, layout, hero, features', () => {
  const head = '---\ntitle: x\nhead:\n  - - script\n    - {}\n    - "fetch(1)"\n---\n\n# x\n';
  assert.match(refusals(head).join(), /frontmatter key head is not allowed/);
  assert.match(refusals('---\n"head": []\n---\nx').join(), /frontmatter key head/);
  assert.match(refusals('---\r\nlayout: home\r\n---\r\nx').join(), /frontmatter key layout/);
  assert.match(refusals('---\nhero:\n  image: x\n---\nx').join(), /frontmatter key hero/);
  assert.deepEqual(frontmatterRefusals('---\ntitle: x\ntags:\n  - head\nimage: /a.webp\n---\nhead: not frontmatter'), []);
  assert.deepEqual(frontmatterRefusals('# no frontmatter\nhead: x'), []);
});

test('link, meta, base, iframe, object, embed, form and portal elements are refused', () => {
  const problems = (md: string) => originProblems(md, ALLOWED);
  for (const tag of ['link', 'meta', 'base', 'iframe', 'object', 'embed', 'form', 'portal']) {
    assert.deepEqual(problems('<' + tag + ' x="y">'), ['<' + tag.toLowerCase() + '> element is not allowed in a post'], tag);
  }
  assert.ok(problems('<LINK x="y">').includes('<link> element is not allowed in a post'));
  assert.ok(problems('<link rel="preconnect" href="&#1;https:&#47;&#47;evil.example">').length > 0);
});

test('a URL hidden behind character references, control characters or a missing slash is foreign', () => {
  const found = (v: string) => foreignOrigins('<img src="' + v + '">', ALLOWED);
  assert.ok(found('&#1;https:&#47;&#47;evil.example').some((u) => u.includes('evil.example')), '&#1;https:&#47;&#47;evil.example');
  assert.ok(found('http:evil.example').some((u) => u.includes('evil.example')), 'http:evil.example');
  assert.ok(found('&#1;https:\\\\evil.example').some((u) => u.includes('evil.example')), '&#1;https:\\\\\\\\evil.example');
  assert.ok(found('ht&Tab;tps&colon;&sol;&sol;evil.example').some((u) => u.includes('evil.example')), 'ht&Tab;tps&colon;&sol;&sol;evil.example');
  assert.ok(found('&#x68;ttps://evil.example').some((u) => u.includes('evil.example')), '&#x68;ttps://evil.example');
  assert.ok(found('wss://evil.example/s').some((u) => u.includes('evil.example')), 'wss://evil.example/s');
  assert.deepEqual(found('/assets/a.png'), []);
});
