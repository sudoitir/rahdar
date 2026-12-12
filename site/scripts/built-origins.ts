/**
 * What a built blog page loads from another origin (ADR-0247 decision 4, ADR-0255).
 *
 * `check-home.ts` reads a post's Markdown before the build; `check-built-origins.ts` runs this on what VitePress
 * rendered, so a way of writing HTML the Markdown check does not foresee still cannot ship. On every element but
 * `<a>` (an `<a href>` is navigation), `src`, `srcset`, `data`, `poster`, `href`, `xlink:href`, `action`, `formaction`,
 * `ping`, `background`, `cite` and `manifest` must be relative or allowed, and so must any other attribute (but
 * `xmlns`) whose value is a URL, the target of a `<meta http-equiv="refresh">` `content`, and everything in CSS
 * that names a URL: `url()`, `@import`, `image-set()` and any quoted string that looks like one, in a `style`
 * attribute or a `<style>` element. CSS escapes and character references are decoded first.
 */
import { ATTR, HTML_TAG } from './post-origins.ts';

const URL_ATTRS = new Set([
  'src', 'srcset', 'data', 'poster', 'href', 'xlink:href', 'action', 'formaction', 'ping', 'background', 'cite', 'manifest',
]);
const CSS_URL = /url\(\s*(?:"([^"]*)"|'([^']*)'|([^)\s"']*))|@import\s+(?:"([^"]*)"|'([^']*)')/gi;
const CSS_STRING = /"([^"]*)"|'([^']*)'/g;
const NAMED: Record<string, string> = { quot: '"', apos: "'", amp: '&', lt: '<', gt: '>', colon: ':', sol: '/', bsol: '\\', Tab: '\t', NewLine: '\n' };

/** An attribute value as the browser reads it: character references decoded. */
function decodeEntities(s: string): string {
  return s.replace(/&(?:#(\d+)|#[xX]([0-9a-fA-F]+)|([A-Za-z]+));?/g, (all, dec, hex, name) => {
    if (dec || hex) {
      const code = dec ? Number(dec) : parseInt(hex, 16);
      return code <= 0x10ffff ? String.fromCodePoint(code) : all;
    }
    return NAMED[name] ?? all;
  });
}

/** CSS with its escapes (\2f, \/) resolved. */
function decodeCss(css: string): string {
  return css.replace(/\\(?:([0-9a-fA-F]{1,6})[ \t\r\n\f]?|([^\n]))/g, (_, hex, ch) => {
    if (!hex) return ch;
    const code = parseInt(hex, 16);
    return code > 0 && code <= 0x10ffff ? String.fromCodePoint(code) : '';
  });
}

/** A URL as a browser reads it: no tab or newline, and a backslash is a slash. */
const normalise = (url: string) => url.replace(/[\t\n\r]/g, '').trim().replace(/\\/g, '/');
const looksForeign = (url: string) => /^(https?:)?\/\//i.test(normalise(url));
const isForeign = (url: string, allowed: RegExp) => looksForeign(url) && !allowed.test(normalise(url));

function cssUrls(css: string): string[] {
  const decoded = decodeCss(css);
  const urls = [...decoded.matchAll(CSS_URL)].map((m) => m[1] ?? m[2] ?? m[3] ?? m[4] ?? m[5] ?? '');
  const strings = [...decoded.matchAll(CSS_STRING)].map((m) => m[1] ?? m[2] ?? '');
  return [...new Set([...urls, ...strings.filter(looksForeign)])].filter(Boolean);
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
    for (const url of urls) if (isForeign(url, allowed)) problems.push(what + ' loads ' + normalise(url));
  };
  for (const [tag] of html.matchAll(HTML_TAG)) {
    const name = /^<([A-Za-z][A-Za-z0-9-]*)/.exec(tag)![1].toLowerCase();
    for (const attr of tag.slice(name.length + 1).matchAll(ATTR)) {
      const key = attr[1].toLowerCase();
      const value = decodeEntities(attr[2] ?? attr[3] ?? attr[4] ?? '');
      const what = '<' + name + ' ' + key + '>';
      if (key === 'style') flag('<' + name + ' style>', cssUrls(value));
      else if (key === 'srcset') flag(what, value.split(',').map((c) => c.trim().split(/\s+/)[0]));
      else if (key === 'ping') flag(what, value.split(/\s+/));
      else if (name === 'a' && (key === 'href' || key === 'xlink:href')) continue;
      else if (key === 'content' && name === 'meta') flag(what, [value, refreshTarget(value)]);
      else if (URL_ATTRS.has(key) || !key.startsWith('xmlns')) flag(what, [value]);
    }
  }
  for (const m of html.matchAll(/<style\b(?:"[^"]*"|'[^']*'|[^>"'])*>([\s\S]*?)<\/style\s*>/gi)) flag('<style>', cssUrls(m[1]));
  return problems;
}
