import { IconClipboardList } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { clusterRoute } from '../../kernel/routing/roots.ts';
import { lazyFeatureView } from '../../kernel/routing/lazy.tsx';
import { carriesWindow, readWindow } from '../../kernel/time/window.ts';

function validateAuditSearch(raw: Record<string, unknown>): Record<string, unknown> {
  const out: Record<string, unknown> = {};
  for (const k of ['user', 'action', 'outcome'] as const) {
    if (typeof raw[k] === 'string' && raw[k]) out[k] = raw[k];
  }
  Object.assign(out, readWindow(raw));
  const event = Number(raw.event);
  if (Number.isInteger(event) && event > 0) out.event = event;
  const parentId = Number(raw.parentId);
  if (Number.isInteger(parentId) && parentId > 0) out.parentId = parentId;
  const page = Number(raw.page);
  if (Number.isFinite(page) && page > 1) out.page = Math.floor(page);
  return out;
}

/** A link to one event, or to the parts of one, must find it whenever it happened. */
const namesNoEvent = (search: Record<string, unknown>) => search.event === undefined && search.parentId === undefined;

const auditRoute = createRoute({
  getParentRoute: () => clusterRoute,
  path: 'audit',
  component: lazyFeatureView('audit', () => import('./AuditView.tsx'), 'AuditView'),
  validateSearch: validateAuditSearch,
  search: { middlewares: [carriesWindow({ when: namesNoEvent })] },
});

/** The audit log of every mutating call against this cluster (non-negotiable #3). */
export const auditFeature = defineFeature({
  contract: CONTRACT,
  id: 'audit',
  routes: { cluster: [auditRoute] },
  nav: [
    {
      group: 'activity',
      order: 20,
      label: 'Audit',
      icon: IconClipboardList,
      path: 'audit',
      keeps: ['user', 'action', 'outcome', 'range', 'from', 'to'],
      hotkey: 'u',
      permission: 'cluster:read',
    },
  ],
});
