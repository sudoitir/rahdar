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
 * needs no `<script>` or `<style>` element and no `style` attribute (CSS `url()` and script loads are not
 * something this check can read reliably), so `originProblems` refuses all three outright.
 */
const URL_IN = /(?:https?:)?\/\/[^\s"'`)<>]+/g;

/** An HTML tag; an attribute value in quotes may hold `>`, and an unclosed quote runs to the end of the text. */
export const HTML_TAG = /<[A-Za-z](?:"[^"]*(?:"|$)|'[^']*(?:'|$)|[^>"'])*>?/g;

/** Every URL that sits inside an HTML tag, wherever the tag is: in prose, in link text, in code, in an attribute. */
function htmlTagUrls(text: string): string[] {
  const out: string[] = [];
  for (const tag of text.matchAll(HTML_TAG)) for (const m of tag[0].matchAll(URL_IN)) out.push(m[0]);
  return out;
}

/** The text with what loads nothing removed: fenced code, inline code, and plain links to another page. */
function withoutLinksAndCode(text: string): string {
  return text
    .replace(/^(```|~~~)[^\n]*\n[\s\S]*?^\1\s*$/gm, '')
    .replace(/`[^`\n]*`/g, '')
    .replace(/(?<!!)\[([^\]]*)\]\((https?:\/\/[^)\s]+)\)/g, (link, label: string) =>
      label.includes('![') || label.includes('<') ? link : '',
    );
}

/** The foreign URLs a post would load, each once, in the order found. */
export function foreignOrigins(text: string, allowed: RegExp[]): string[] {
  const found = [...htmlTagUrls(text), ...[...withoutLinksAndCode(text).matchAll(URL_IN)].map((m) => m[0])];
  return [...new Set(found.filter((u) => /^(https?:)?\/\//.test(u) && !allowed.some((a) => a.test(u))))];
}

/** What a post may not contain at all: a `<script>` or `<style>` element, or a `style` attribute. */
export function rawHtmlRefusals(text: string): string[] {
  const found = new Set<string>();
  for (const [tag] of text.matchAll(HTML_TAG)) {
    const name = /^<([A-Za-z][A-Za-z0-9-]*)/.exec(tag)?.[1].toLowerCase();
    if (name === 'script' || name === 'style') found.add('<' + name + '> element');
    else if (/\sstyle\s*=/i.test(tag.replace(/^<[A-Za-z][A-Za-z0-9-]*/, ''))) found.add('style attribute');
  }
  return [...found];
}

/** Every problem a post has: each foreign URL, and each raw HTML construct a post may not use. */
export function originProblems(text: string, allowed: RegExp[]): string[] {
  return [
    ...foreignOrigins(text, allowed).map((u) => 'origin not allowed: ' + u),
    ...rawHtmlRefusals(text).map((r) => r + ' is not allowed in a post'),
  ];
}
