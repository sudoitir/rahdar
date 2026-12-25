import { IconLayoutGrid } from '@tabler/icons-react';
import { createRoute } from '@tanstack/react-router';

import { CONTRACT, defineFeature } from '../../kernel/feature.ts';
import { lazyFeatureView, lazySlot } from '../../kernel/routing/lazy.tsx';
import { rootRoute } from '../../kernel/routing/roots.ts';
import { validateBoardSearch } from './search.ts';

const boardsRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'boards',
  component: lazyFeatureView('boards', () => import('./BoardsPage.tsx'), 'BoardsPage'),
});

const boardRoute = createRoute({
  getParentRoute: () => rootRoute,
  path: 'boards/$boardId',
  // The window last looked at is not carried here: a board opens with its own.
  validateSearch: validateBoardSearch,
  component: lazyFeatureView('boards', () => import('./BoardPage.tsx'), 'BoardPage'),
});

/** Boards an operator puts together from charts, figures, top lists and alerts, over any of the clusters. */
export const boardsFeature = defineFeature({
  contract: CONTRACT,
  id: 'boards',
  routes: { root: [boardsRoute, boardRoute] },
  slots: {
    'chart.actions': [
      { id: 'boards.add', order: 10, Component: lazySlot(() => import('./AddToBoard.tsx'), 'AddToBoard') },
    ],
  },
  estateNav: [{ group: 'overview', order: 15, label: 'Boards', icon: IconLayoutGrid, path: 'boards' }],
});
