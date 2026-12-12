/**
 * The Content-Security-Policy of every built blog page (ADR-0256), shared by the VitePress config that writes it
 * and by `check-built-origins.ts` that demands it. A meta tag cannot carry `frame-ancestors` or `report-uri`.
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

/** Whether built HTML carries the blog's policy in a `<meta http-equiv="Content-Security-Policy">`. */
export function hasBlogCsp(html: string): boolean {
  for (const [tag] of html.matchAll(/<meta\b[^>]*>/gi)) {
    if (!/http-equiv\s*=\s*["']?Content-Security-Policy["'\s>]/i.test(tag)) continue;
    const content = /content\s*=\s*"([^"]*)"/i.exec(tag)?.[1].replace(/&#39;|&apos;/g, "'");
    if (content === BLOG_CSP) return true;
  }
  return false;
}
