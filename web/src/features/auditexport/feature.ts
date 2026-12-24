import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazySlot } from '../../kernel/routing/lazy.tsx';

/** Administration, Audit trail, Integrity: whether somebody can show that the trail is as it was written (ADR-0306). */
export const auditexportFeature = defineFeature({
  contract: CONTRACT,
  id: 'auditexport',
  slots: {
    'admin.tabs': [
      {
        id: 'integrity',
        order: 5,
        title: 'Integrity',
        group: 'audit',
        Component: lazySlot(() => import('./IntegrityPanel.tsx'), 'IntegrityPanel', '20rem'),
      },
    ],
  },
});
