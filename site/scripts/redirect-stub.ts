/**
 * The page written at an address under /fa/ or /zh/ for a page that exists in English only (ADR-0276). The
 * reference tree and the problem types have no translation, an old language switcher linked them, and Search Console
 * reported each as a 404. The stub sends a reader on, names the English page as canonical and stays out of search.
 */
const escape = (text: string): string => text.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');

/** `origin` ends with a slash; `path` is the English page's address, `/reference/architecture`. */
export function redirectStub(origin: string, path: string): string {
  const href = escape(path);
  return [
    '<!DOCTYPE html>',
    '<html lang="en">',
    '<head>',
    '<meta charset="utf-8">',
    '<title>This page is in English</title>',
    '<meta name="robots" content="noindex">',
    `<link rel="canonical" href="${escape(origin + path.slice(1))}">`,
    `<meta http-equiv="refresh" content="0; url=${href}">`,
    '</head>',
    `<body><p>This page is in English only: <a href="${href}">read it in English</a>.</p></body>`,
    '</html>',
    '',
  ].join('\n');
}
