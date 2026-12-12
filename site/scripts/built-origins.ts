/**
 * What a built blog page loads from another origin (ADR-0247 decision 4, ADR-0255).
 *
 * `check-home.ts` reads a post's Markdown before the build; `check-built-origins.ts` runs this on what VitePress
 * rendered, so a way of writing HTML the Markdown check does not foresee still cannot ship. On every element but
 * `<a>` (an `<a href>` is navigation), `src`, `srcset`, `data`, `poster`, `href` and `xlink:href` must be
 * relative or allowed; so must each `url()` and `@import` in a `style` attribute or a `<style>` element.
 */
import { HTML_TAG } from './post-origins.ts';

const URL_ATTRS = new Set(['src', 'srcset', 'data', 'poster', 'href', 'xlink:href']);
const ATTR = /([^\s"'<>\/=]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?/g;
const CSS_URL = /url\(\s*(?:"([^"]*)"|'([^']*)'|([^)\s"']*))|@import\s+(?:"([^"]*)"|'([^']*)')/gi;

const isForeign = (url: string, allowed: RegExp) => /^(https?:)?\/\//i.test(url.trim()) && !allowed.test(url.trim());

function cssUrls(css: string): string[] {
  return [...css.matchAll(CSS_URL)].map((m) => m[1] ?? m[2] ?? m[3] ?? m[4] ?? m[5] ?? '').filter(Boolean);
}

/** One problem per foreign load in a built page's HTML. */
export function builtOriginProblems(html: string, allowed: RegExp): string[] {
  const problems: string[] = [];
  const flag = (what: string, urls: string[]) => {
    for (const url of urls) if (isForeign(url, allowed)) problems.push(what + ' loads ' + url);
  };
  for (const [tag] of html.matchAll(HTML_TAG)) {
    const name = /^<([A-Za-z][A-Za-z0-9-]*)/.exec(tag)![1].toLowerCase();
    for (const attr of tag.slice(name.length + 1).matchAll(ATTR)) {
      const key = attr[1].toLowerCase();
      const value = attr[2] ?? attr[3] ?? attr[4] ?? '';
      if (key === 'style') flag('<' + name + ' style>', cssUrls(value));
      else if (URL_ATTRS.has(key) && !(name === 'a' && (key === 'href' || key === 'xlink:href'))) {
        flag('<' + name + ' ' + key + '>', key === 'srcset' ? value.split(',').map((c) => c.trim().split(/\s+/)[0]) : [value]);
      }
    }
  }
  for (const m of html.matchAll(/<style\b(?:"[^"]*"|'[^']*'|[^>"'])*>([\s\S]*?)<\/style\s*>/gi)) flag('<style>', cssUrls(m[1]));
  return problems;
}
