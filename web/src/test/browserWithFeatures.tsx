import type { ReactElement } from 'react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createMemoryHistory, createRootRoute, createRouter, RouterProvider } from '@tanstack/react-router';

import { FEATURES } from '../app/features.ts';
import { FeatureProvider } from '../kernel/FeatureProvider.tsx';
import { renderThemed, type Scheme } from './browser.tsx';

/**
 * `ui` in one colour scheme with the application's features installed, for a shell part that lists them (the
 * shortcuts help, the navigation). It sits in a router on an estate address, as the shell's parts do: they read
 * where the operator is. One Mantine provider only: a second one would set its own scheme on the page.
 * Its own file, so only the tests that need every feature load them: the rest of the browser tests stay small.
 */
export function renderThemedWithFeatures(ui: ReactElement, scheme: Scheme) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } });
  const router = createRouter({
    routeTree: createRootRoute({ component: () => ui }),
    history: createMemoryHistory({ initialEntries: ['/'] }),
  });
  return renderThemed(
    <QueryClientProvider client={client}>
      <FeatureProvider features={FEATURES}>
        <RouterProvider router={router} />
      </FeatureProvider>
    </QueryClientProvider>,
    scheme,
  );
}
