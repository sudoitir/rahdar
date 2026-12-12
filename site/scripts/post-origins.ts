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
 */
const URL_IN = /(?:https?:)?\/\/[^\s"'`)<>]+/g;

/** Every URL that sits inside an HTML tag, wherever the tag is: in prose, in link text, in code, in an attribute. */
function htmlTagUrls(text: string): string[] {
  const out: string[] = [];
  for (const tag of text.matchAll(/<[A-Za-z][^>]*>/g)) for (const m of tag[0].matchAll(URL_IN)) out.push(m[0]);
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
