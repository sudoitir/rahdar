/**
 * The page written at an address that only sends a reader on, because static hosting has no redirects. Two kinds:
 *
 *  - `redirectStub`: an address under /fa/ or /zh/ for a page that exists in English only (ADR-0276). The reference
 *    tree and the problem types have no translation, an old language switcher linked them, and Search Console reported
 *    each as a 404. It was never a page, so it stays out of search.
 *  - `moveStub`: the old address of a page that moved (ADR-0309). It has no noindex: a search engine reads the instant
 *    refresh and the canonical as a permanent move, and noindex would drop the address instead of moving it.
 */
const escape = (text: string): string => text.replace(/&/g, '&amp;').replace(/"/g, '&quot;').replace(/</g, '&lt;');

/** `origin` ends with a slash; `path` is the address to go to, `/reference/architecture`. */
function stub(origin: string, path: string, words: { title: string; lead: string; link: string }, noindex: boolean): string {
  const href = escape(path);
  return [
    '<!DOCTYPE html>',
    '<html lang="en">',
    '<head>',
    '<meta charset="utf-8">',
    `<title>${words.title}</title>`,
    ...(noindex ? ['<meta name="robots" content="noindex">'] : []),
    `<link rel="canonical" href="${escape(origin + path.slice(1))}">`,
    `<meta http-equiv="refresh" content="0; url=${href}">`,
    '</head>',
    `<body><p>${words.lead}: <a href="${href}">${words.link}</a>.</p></body>`,
    '</html>',
    '',
  ].join('\n');
}

export const redirectStub = (origin: string, path: string): string =>
  stub(origin, path, { title: 'This page is in English', lead: 'This page is in English only', link: 'read it in English' }, true);

export const moveStub = (origin: string, path: string): string =>
  stub(origin, path, { title: 'This page has moved', lead: 'This page has moved', link: 'go to its new address' }, false);
