/**
 * The estate's navigation headings, in the order its sidebar shows them (ADR-0235). The list is closed, like a
 * cluster's groups (`groups.ts`): a feature names one for each estate entry it contributes, a plugin's entries are
 * under Messaging or Plugins, and adding a heading is a kernel change.
 */
export const ESTATE_NAV_GROUPS = [
  { id: 'overview', label: 'Overview' },
  { id: 'messaging', label: 'Messaging' },
  { id: 'activity', label: 'Activity' },
  { id: 'plugins', label: 'Plugins' },
  { id: 'administration', label: 'Administration' },
] as const;

export type EstateNavGroupId = (typeof ESTATE_NAV_GROUPS)[number]['id'];
