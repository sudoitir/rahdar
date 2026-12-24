/** What the address holds about this page: the view, the cluster it is narrowed to, and the page. */
export interface EstateAlertsSearch {
  view?: 'week';
  cluster?: string;
  page?: number;
}

export function estateAlertsSearch(raw: Record<string, unknown>): EstateAlertsSearch {
  const page = Number(raw.page);
  return {
    ...(raw.view === 'week' ? { view: 'week' as const } : {}),
    ...(typeof raw.cluster === 'string' && raw.cluster ? { cluster: raw.cluster } : {}),
    ...(Number.isFinite(page) && page > 1 ? { page: Math.floor(page) } : {}),
  };
}
