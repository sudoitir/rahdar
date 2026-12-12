/**
 * What a built blog page loads from another origin (ADR-0247 decision 4, ADR-0255).
 *
 * `check-home.ts` reads a post's Markdown before the build; `check-built-origins.ts` runs this on what VitePress
 * rendered, so a way of writing HTML the Markdown check does not foresee still cannot ship. On every element but
 * `<a>` (an `<a href>` is navigation), `src`, `srcset`, `data`, `poster`, `href`, `xlink:href`, `action`, `formaction`,
 * `ping`, `background`, `cite` and `manifest` must be relative or allowed, and so must any other attribute (but
 * `xmlns`) whose value is a URL, the target of a `<meta http-equiv="refresh">` `content`, a `<link>` that preconnects, prefetches or preloads, and everything in CSS
 * that names a URL: `url()`, `@import`, `image-set()` and any quoted string that looks like one, in a `style`
 * attribute or a `<style>` element. CSS escapes and character references are decoded first, then a value is resolved
 * as a browser does (control characters and whitespace dropped, `http:x`, `//x` and `\\x` resolved against the page) and
 * is foreign when it reaches an http, https, ws, wss or ftp origin other than https://rahdar.dev. A `javascript:` URL
 * in any attribute, `<a>` included, is a problem too.
 */
import { ATTR, HTML_TAG, decodeEntities, foreignUrl, isScriptUrl } from './post-origins.ts';

const URL_ATTRS = new Set([
  'src', 'srcset', 'data', 'poster', 'href', 'xlink:href', 'action', 'formaction', 'ping', 'background', 'cite', 'manifest',
]);
const CSS_URL = /url\(\s*(?:"([^"]*)"|'([^']*)'|([^)\s"']*))|@import\s+(?:"([^"]*)"|'([^']*)')/gi;
const CSS_STRING = /"([^"]*)"|'([^']*)'/g;

/** CSS with its escapes (\2f, \/) resolved. */
function decodeCss(css: string): string {
  return css.replace(/\\(?:([0-9a-fA-F]{1,6})[ \t\r\n\f]?|([^\n]))/g, (_, hex, ch) => {
    if (!hex) return ch;
    const code = parseInt(hex, 16);
    return code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : '';
  });
}

/** The URL a value would load from another origin, resolved as a browser does (`foreignUrl`), when it is not allowed. */
const foreignHref = (url: string, allowed: RegExp): string | null => {
  const href = foreignUrl(url);
  return href !== null && !allowed.test(href) ? href : null;
};
const REL_FETCH = new Set(['preconnect', 'dns-prefetch', 'prefetch', 'preload', 'modulepreload', 'prerender']);

function cssUrls(css: string): string[] {
  const decoded = decodeCss(css);
  const urls = [...decoded.matchAll(CSS_URL)].map((m) => m[1] ?? m[2] ?? m[3] ?? m[4] ?? m[5] ?? '');
  const strings = [...decoded.matchAll(CSS_STRING)].map((m) => m[1] ?? m[2] ?? '');
  return [...new Set([...urls, ...strings.filter((s) => foreignUrl(s) !== null)])].filter(Boolean);
}

/** The URL a `<meta http-equiv="refresh">` content names: `0; url=...`, `0;...` or the URL alone. */
function refreshTarget(content: string): string {
  const rest = content.includes(';') || content.includes(',') ? content.replace(/^[^;,]*[;,]/, '') : content;
  return rest.trim().replace(/^url\s*=\s*/i, '').replace(/^['"]/, '');
}

/** One problem per foreign load in a built page's HTML. */
export function builtOriginProblems(html: string, allowed: RegExp): string[] {
  const problems: string[] = [];
  const flag = (what: string, urls: string[]) => {
    for (const url of urls) {
      const href = foreignHref(url, allowed);
      if (href) problems.push(what + ' loads ' + href);
      else if (isScriptUrl(url)) problems.push(what + ' runs script');
    }
  };
  for (const [tag] of html.matchAll(HTML_TAG)) {
    const name = /^<([A-Za-z][A-Za-z0-9-]*)/.exec(tag)![1].toLowerCase();
    const attrs = [...tag.slice(name.length + 1).matchAll(ATTR)];
    const rel = (attrs.find((x) => x[1].toLowerCase() === 'rel')?.slice(2).find((v) => v !== undefined) ?? '').toLowerCase();
    const fetchRel = name === 'link' ? rel.split(/\s+/).find((r) => REL_FETCH.has(r)) : undefined;
    for (const attr of attrs) {
      const key = attr[1].toLowerCase();
      const value = decodeEntities(attr[2] ?? attr[3] ?? attr[4] ?? '');
      const what = fetchRel && key === 'href' ? '<link rel=' + fetchRel + ' href>' : '<' + name + ' ' + key + '>';
      if (key === 'style') flag('<' + name + ' style>', cssUrls(value));
      else if (key === 'srcset') flag(what, value.split(',').map((c) => c.trim().split(/\s+/)[0]));
      else if (key === 'ping') flag(what, value.split(/\s+/));
      else if (name === 'a' && (key === 'href' || key === 'xlink:href')) {
        if (isScriptUrl(value)) problems.push(what + ' runs script');
      }
      else if (key === 'content' && name === 'meta') flag(what, [value, refreshTarget(value)]);
      else if (URL_ATTRS.has(key) || !key.startsWith('xmlns')) flag(what, [value]);
    }
  }
  for (const m of html.matchAll(/<style\b(?:"[^"]*"|'[^']*'|[^>"'])*>([\s\S]*?)<\/style\s*>/gi)) flag('<style>', cssUrls(m[1]));
  return problems;
}
