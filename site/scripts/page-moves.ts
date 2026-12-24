/**
 * Published addresses that moved, old address to new (ADR-0309). `config.ts` writes a redirect page at each old one and
 * `built-site.ts` checks it. An address is written the way the site serves it: `/guide/kafka`, or `/reference/` for a
 * folder's index, which also answers `/reference`.
 *
 * A decision record that is renamed or renumbered after it reached main gets a line here: its old address is in search
 * results and other people's links. The build fails until it has one. A record renumbered before its merge was never
 * published and needs none.
 */
export const PAGE_MOVES: Readonly<Record<string, string>> = {
  '/reference/': '/reference/architecture',
  // Never a page: the address of the Helm repository, which people open in a browser too.
  '/charts/': '/guide/kubernetes',
};

/** The file GitHub Pages serves for an address: `/x` is `x.html`, `/x/` is `x/index.html`. */
export const moveFile = (address: string): string => address.slice(1) + (address.endsWith('/') ? 'index.html' : '.html');
