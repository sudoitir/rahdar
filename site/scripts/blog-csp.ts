/**
 * The Content-Security-Policy of every built blog page (ADR-0256), shared by the VitePress config that writes it
 * and by `check-built-origins.ts` that demands it. A meta policy governs only what follows it, so it goes first. A meta tag cannot carry `frame-ancestors` or `report-uri`.
 */
export const BLOG_CSP = [
  "default-src 'self'",
  "img-src 'self' data: https://rahdar.dev",
  "media-src 'self' https://rahdar.dev",
  "font-src 'self'",
  "style-src 'self' 'unsafe-inline'",
  "script-src 'self' 'unsafe-inline'",
  "connect-src 'self'",
  "frame-src 'none'",
  "object-src 'none'",
  "base-uri 'self'",
  "form-action 'self'",
].join('; ');

const CSP_META = '<meta http-equiv="Content-Security-Policy" content="' + BLOG_CSP + '">';
const CHARSET = /^\s*<meta\s+charset\s*=\s*["']?[\w-]+["']?\s*\/?>/i;

/**
 * The page with the policy right after `<meta charset>`, which must stay in the first 1024 bytes. VitePress writes
 * the config head, the frontmatter head, the stylesheets and the scripts after it, so none of them runs before it.
 */
export function withBlogCsp(html: string): string {
  const head = /<head\b[^>]*>/i.exec(html);
  if (!head) throw new Error('a blog page has no <head>');
  const at = head.index + head[0].length;
  const charset = CHARSET.exec(html.slice(at));
  const end = at + (charset ? charset[0].length : 0);
  return html.slice(0, end) + '\n    ' + CSP_META + html.slice(end);
}

/** Whether built HTML carries the blog's policy as the first element of the head, after `<meta charset>` only. */
export function hasBlogCsp(html: string): boolean {
  const head = /<head\b[^>]*>/i.exec(html);
  if (!head) return false;
  let rest = html.slice(head.index + head[0].length);
  rest = rest.replace(CHARSET, '');
  const tag = /^\s*<meta\b[^>]*>/i.exec(rest)?.[0];
  if (!tag || !/http-equiv\s*=\s*["']?Content-Security-Policy["'\s>]/i.test(tag)) return false;
  const content = /content\s*=\s*"([^"]*)"/i.exec(tag)?.[1].replace(/&#39;|&apos;/g, "'");
  return content === BLOG_CSP;
}
