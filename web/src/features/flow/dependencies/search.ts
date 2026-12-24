export const START_TYPES = ['APPLICATION', 'DESTINATION', 'SUBSCRIPTION', 'CLUSTER'] as const;
export type StartType = (typeof START_TYPES)[number];

const NAMED_BY = ['CLIENT_ID', 'USER', 'HOST', 'NOTHING'] as const;
export type NamedBy = (typeof NAMED_BY)[number];

/** The Dependencies page's navigable state: what the question starts from, which way it goes and how it is shown. */
export interface DependencySearch {
  type?: StartType;
  cluster?: string;
  name?: string;
  /** What an application's name was taken from. */
  by?: NamedBy;
  /** Set for what it needs; left out for what stops without it. */
  way?: 'needs';
  view?: 'table';
  /** What the pane shows, by its key. */
  open?: string;
}

const text = (value: unknown) => {
  if (typeof value === 'number') return String(value);
  return typeof value === 'string' && value ? value : undefined;
};

export function validateDependencySearch(raw: Record<string, unknown>): DependencySearch {
  const out: DependencySearch = {};
  const type = START_TYPES.find((t) => t === raw.type);
  const by = NAMED_BY.find((n) => n === raw.by);
  const [cluster, name, open] = [text(raw.cluster), text(raw.name), text(raw.open)];
  if (type) out.type = type;
  if (cluster) out.cluster = cluster;
  if (name) out.name = name;
  if (by) out.by = by;
  if (raw.way === 'needs') out.way = 'needs';
  if (raw.view === 'table') out.view = 'table';
  if (open) out.open = open;
  return out;
}

/** Whether the address names something to start from. */
export function hasStart(s: DependencySearch): boolean {
  if (s.type === 'CLUSTER') return Boolean(s.cluster);
  if (s.type === 'APPLICATION') return Boolean(s.name && s.by);
  return Boolean(s.type && s.name && s.cluster);
}
