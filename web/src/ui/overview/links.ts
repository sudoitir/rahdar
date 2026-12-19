/** How strongly a state is worded: `neutral` is quiet, `warning` and `danger` are the only ones that take colour. */
export type OverviewTone = 'neutral' | 'warning' | 'danger';

/** Where a part sends the operator: an in-app path with its search, worded by the feature that owns the page. */
export interface OverviewLink {
  label: string;
  to: string;
  search?: Readonly<Record<string, string>>;
}

/** The address of a link: its path, then its search when it has one. */
export function overviewHref({ to, search }: Pick<OverviewLink, 'to' | 'search'>): string {
  const query = search ? new URLSearchParams(search).toString() : '';
  return query ? `${to}?${query}` : to;
}
