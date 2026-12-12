/**
 * Which foreign origins a blog post's Markdown would load (ADR-0247 decision 4, as amended by ADR-0255).
 *
 * A post may link out to cite a source, and a URL inside code is an example: neither loads anything. Everything
 * else that names an origin outside the allowlist is a problem: an image, raw HTML, an autolink, a bare URL.
 *
 * Raw HTML is read first, on the text exactly as written, because VitePress renders HTML anywhere in a post
 * (inside link text, inside an HTML block that contains fence lines, around backticks), so nothing may be
 * stripped before it is checked. Then fenced code, inline code and plain Markdown links are removed, and every
 * URL left is checked. A link whose text holds an image (`[![badge](…)](…)`) or HTML is not a plain link.
 *
 * A tag is found with a quote-aware pattern, so a `>` inside an attribute value does not end it early. A post
 * needs no `<script>`, `<style>`, `<link>`, `<meta>`, `<base>`, `<iframe>`, `<object>`, `<embed>`, `<form>` or `<portal>`
 * element (a `<link rel="preconnect">` opens a connection the Content-Security-Policy does not govern) and no `style`
 * attribute (CSS `url()` and script loads are not something this check can read reliably), so `originProblems`
 * refuses all of them outright. An attribute value is read as a browser reads it: character references decoded,
 * control characters and whitespace dropped, then resolved against the post's own page (`foreignUrl`).
 *
 * A post is Markdown, not a Vue template. A URL can be built at run time (`:src="'https:/' + '/x'"`) where neither
 * this check nor the rendered page shows it, so a Vue binding or directive (`:src`, `@click`, `#slot`, `v-html`),
 * an interpolation or a capitalised (component) tag outside code, and a Vue built-in tag, are refused too. A
 * capitalised tag in a code sample (`<groupId>`) is only text, and a component could load nothing without a binding.
 *
 * Script can run without a `<script>` element: an inline event handler (`onerror="…"`), or a `javascript:`,
 * `vbscript:` or `data:text/html` URL in an attribute or a Markdown link. A post needs none of them, so they are
 * refused. VitePress compiles `{{ }}` as a Vue expression wherever it is not in a fenced block, and also inside
 * inline code and between the fence lines of an HTML block, so a post may not contain `{{` at all.
 * VitePress turns some frontmatter into markup: `head` writes any tag, script included, into the page head, and
 * `layout`, `hero` and `features` make the theme render images and links of the author's choosing. A post needs
 * none of them (`frontmatterRefusals`).
 * `foreignOrigins` cannot see a URL built at run time; the Content-Security-Policy of ADR-0256 is the backstop.
 */
const URL_IN = /(?:https?:)?\/\/[^\s"'`)<>]+/g;

/** One attribute of a tag's text: its name, and its value when it has one. */
export const ATTR = /([^\s"'<>\/=]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?/g;

/** SVG elements whose names hold capitals; any other tag name with one is taken for a component. */
const SVG_TAGS = new Set(
  ['foreignObject', 'linearGradient', 'radialGradient', 'clipPath', 'textPath', 'animateMotion', 'animateTransform'].map((t) =>
    t.toLowerCase(),
  ),
);
/** Tags Vue itself handles, whatever their case, in code or not (an HTML block can hold fence lines). */
const VUE_TAGS = new Set(['clientonly', 'component', 'template', 'slot', 'transition', 'transition-group', 'keep-alive', 'teleport', 'suspense']);

/** An HTML tag; an attribute value in quotes may hold `>`, and an unclosed quote runs to the end of the text. */
export const HTML_TAG = /<[A-Za-z](?:"[^"]*(?:"|$)|'[^']*(?:'|$)|[^>"'])*>?/g;

/** Elements a post may not contain: they load or connect without being a link or an image the check can read. */
const FORBIDDEN_TAGS = new Set(['script', 'style', 'link', 'meta', 'base', 'iframe', 'object', 'embed', 'form', 'portal']);

/** Where a URL a browser would load is read from: the origin a post is served from, and the schemes that reach out. */
const PAGE = 'https://rahdar.dev/blog/x';
const NETWORK_PROTOCOLS = new Set(['http:', 'https:', 'ws:', 'wss:', 'ftp:']);

const NAMED: Record<string, string> = {
  quot: '"', apos: "'", amp: '&', lt: '<', gt: '>', colon: ':', sol: '/', bsol: '\\', Tab: '\t', NewLine: '\n',
  period: '.', comma: ',', semi: ';', equals: '=', quest: '?', num: '#', percnt: '%', commat: '@', lowbar: '_', hyphen: '-',
};

/** An attribute value as the browser reads it: character references decoded (the semicolon is optional). */
export function decodeEntities(s: string): string {
  return s.replace(/&(?:#(\d+)|#[xX]([0-9a-fA-F]+)|([A-Za-z]+));?/g, (all, dec, hex, name) => {
    if (dec || hex) {
      const code = dec ? Number(dec) : parseInt(hex, 16);
      return code <= 0x10ffff ? String.fromCodePoint(code) : all;
    }
    return NAMED[name] ?? all;
  });
}

/** A URL value after decoding, with control characters and whitespace removed wherever they are, as the URL parser does. */
const stripped = (value: string): string => decodeEntities(value).replace(/[\u0000-\u0020\u007f]/g, '');

/**
 * The absolute URL a browser would load for an attribute value when it names a network origin other than the
 * site's own (https://rahdar.dev), else `null`. `http:evil.example`, `//evil.example`, `\\\\evil.example` and a value
 * hidden behind character references or control characters all resolve to their real target.
 */
export function foreignUrl(value: string): string | null {
  const v = stripped(value);
  if (!v) return null;
  let url: URL;
  try {
    url = new URL(v, PAGE);
  } catch {
    return null;
  }
  return NETWORK_PROTOCOLS.has(url.protocol) && url.origin !== new URL(PAGE).origin ? url.href : null;
}

/** The candidates one attribute holds: each `srcset` entry, each `ping` URL, or the whole value. */
function urlCandidates(key: string, value: string): string[] {
  const decoded = decodeEntities(value);
  if (key === 'srcset') return decoded.split(',').map((c) => c.trim().split(/\s+/)[0]);
  if (key === 'ping') return decoded.split(/\s+/);
  return [decoded];
}

/** Every URL that sits inside an HTML tag, wherever the tag is: in prose, in link text, in code, in an attribute. */
function htmlTagUrls(text: string): string[] {
  const out: string[] = [];
  for (const [tag] of text.matchAll(HTML_TAG)) {
    // Resolved like the attribute values below, so one URL is reported once, in one form.
    for (const m of tag.matchAll(URL_IN)) out.push(foreignUrl(m[0]) ?? m[0]);
    for (const attr of tag.matchAll(ATTR)) {
      for (const c of urlCandidates(attr[1].toLowerCase(), attr[2] ?? attr[3] ?? attr[4] ?? '')) {
        const u = foreignUrl(c);
        if (u) out.push(u);
      }
    }
  }
  return out;
}

/** A URL as a browser reads it for its scheme: character references decoded, whitespace and controls dropped. */
const schemeOf = (value: string): string => stripped(value).toLowerCase();
const SCRIPT_URL = /^(?:javascript|vbscript|data:text\/html)/;

/** Whether an attribute value is a URL that runs script. */
export const isScriptUrl = (value: string): boolean => SCRIPT_URL.test(schemeOf(value));

/** The text without fenced code and inline code. */
function withoutCode(text: string): string {
  return text.replace(/^(```|~~~)[^\n]*\n[\s\S]*?^\1\s*$/gm, '').replace(/`[^`\n]*`/g, '');
}

/** The text with what loads nothing removed: code, and plain links to another page. */
function withoutLinksAndCode(text: string): string {
  return withoutCode(text)
    .replace(/(?<!!)\[([^\]]*)\]\((https?:\/\/[^)\s]+)\)/g, (link, label: string) =>
      label.includes('![') || label.includes('<') ? link : '',
    );
}

/** The foreign URLs a post would load, each once, in the order found. */
export function foreignOrigins(text: string, allowed: RegExp[]): string[] {
  const found = [...htmlTagUrls(text), ...[...withoutLinksAndCode(text).matchAll(URL_IN)].map((m) => foreignUrl(m[0]) ?? m[0])];
  return [...new Set(found.filter((u) => /^(?:(?:https?|wss?|ftp):)?\/\//.test(u) && !allowed.some((a) => a.test(u))))];
}

/** What a post may not contain at all: a `<script>`, `<link>`, `<meta>`, `<base>` or similar element, a style attribute, or anything of Vue's. */
export function rawHtmlRefusals(text: string): string[] {
  const found = new Set<string>();
  for (const [tag] of text.matchAll(HTML_TAG)) {
    const written = /^<([A-Za-z][A-Za-z0-9-]*)/.exec(tag)![1];
    const name = written.toLowerCase();
    if (FORBIDDEN_TAGS.has(name)) found.add('<' + name + '> element');
    else if (VUE_TAGS.has(name)) found.add('component tag <' + written + '>');
    for (const attr of tag.slice(written.length + 1).matchAll(ATTR)) {
      const key = attr[1].toLowerCase();
      if (/^[:@#]|^v-/.test(key)) found.add('Vue binding or directive ' + attr[1]);
      else if (key.startsWith('on')) found.add('event handler attribute ' + attr[1]);
      else if (key.endsWith('style')) found.add('style attribute');
      if (isScriptUrl(attr[2] ?? attr[3] ?? attr[4] ?? '')) found.add('script URL in ' + attr[1]);
    }
  }
  const prose = withoutCode(text);
  for (const [tag] of prose.matchAll(HTML_TAG)) {
    const written = /^<([A-Za-z][A-Za-z0-9-]*)/.exec(tag)![1];
    if (/[A-Z]/.test(written) && !SVG_TAGS.has(written.toLowerCase())) found.add('component tag <' + written + '>');
  }
  if (text.includes('{{')) found.add('{{ }} interpolation');
  if (/(?:\]\(|^[ ]{0,3}\[[^\]]*\]:)\s*<?\s*(?:javascript|vbscript|data:text\/html)/im.test(decodeEntities(prose)))
    found.add('script URL in a Markdown link');
  return [...found];
}

/** Frontmatter keys VitePress renders as markup that can load or run something. */
const MARKUP_KEYS = ['head', 'layout', 'hero', 'features'];

/** The frontmatter keys a post may not set; a key is read at the start of a line, quoted or not. */
export function frontmatterRefusals(text: string): string[] {
  const block = /^\uFEFF?---[ \t]*\r?\n([\s\S]*?)\r?\n(?:---|\.\.\.)[ \t]*(?:\r?\n|$)/.exec(text)?.[1] ?? '';
  const keys = [...block.matchAll(/^["']?([A-Za-z_][\w-]*)["']?[ \t]*:/gm)].map((m) => m[1]);
  return MARKUP_KEYS.filter((k) => keys.includes(k)).map((k) => 'frontmatter key ' + k);
}

/** Every problem a post has: each foreign URL, and each raw HTML construct a post may not use. */
export function originProblems(text: string, allowed: RegExp[]): string[] {
  return [
    ...foreignOrigins(text, allowed).map((u) => 'origin not allowed: ' + u),
    ...rawHtmlRefusals(text).map((r) => r + ' is not allowed in a post'),
    ...frontmatterRefusals(text).map((r) => r + ' is not allowed in a post'),
  ];
}
