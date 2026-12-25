import { useState, type ReactElement, type ReactNode } from 'react';
import { createTheme, MantineProvider, mergeThemeOverrides, Popover } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, type RenderOptions } from '@testing-library/react';
import { createMemoryHistory, RouterProvider } from '@tanstack/react-router';

import { FEATURES } from '../app/features.ts';
import { createAppRouter } from '../app/router.ts';
import { pluginClustersKey } from '../kernel/clusters/pluginClusters.ts';
import type { RahdarFeature } from '../kernel/feature.ts';
import { ActionHostProvider } from '../kernel/actions/ActionHost.tsx';
import { FeatureProvider } from '../kernel/FeatureProvider.tsx';
import { theme } from '../theme.ts';

// jsdom has no layout, so Mantine's popover cannot tell a clipped reference from an unmeasured one. It hides
// a dropdown it believes clipped (`display: none`), and whether it does depends on timing: a menu that
// opened in one run is invisible to a role query in the next, under load. `env="test"` would stop that, but
// also renders every transition in its end state, which other tests rely on. Only the hiding is turned off.
const testTheme = mergeThemeOverrides(
  theme,
  createTheme({ components: { Popover: Popover.extend({ defaultProps: { hideDetached: false } }) } }),
);

/** A fresh QueryClient per render, retries off so a mocked error surfaces at once. */
function makeClient() {
  return new QueryClient({
    defaultOptions: { queries: { retry: false, gcTime: 0 } },
  });
}

function AppProviders({ children, client }: { children: ReactNode; client?: QueryClient }) {
  const [own] = useState(makeClient);
  return (
    <MantineProvider theme={testTheme} defaultColorScheme="dark">
      <QueryClientProvider client={client ?? own}>
        <FeatureProvider features={FEATURES}>{children}</FeatureProvider>
      </QueryClientProvider>
    </MantineProvider>
  );
}

/** A component rendered alone gets the action host its layout would give it. */
function Providers({ children, client }: { children: ReactNode; client?: QueryClient }) {
  return (
    <AppProviders client={client}>
      <ActionHostProvider>{children}</ActionHostProvider>
    </AppProviders>
  );
}

/** Renders `ui` under the providers; `client` is the QueryClient it runs against, for a test that inspects the cache. */
export function renderWithProviders(ui: ReactElement, options?: RenderOptions) {
  const client = makeClient();
  // A cluster's layout shows a view once it knows whose cluster it is, so a view rendered alone knows it too: a broker's.
  client.setQueryDefaults(pluginClustersKey, { gcTime: Infinity });
  client.setQueryData(pluginClustersKey, []);
  const result = render(ui, {
    wrapper: ({ children }) => <Providers client={client}>{children}</Providers>,
    ...options,
  });
  return { ...result, client };
}

/**
 * The whole application at `path`: the composed route tree of `features`, with the shell, over an
 * in-memory history. For what only the real router shows — which view an address reaches, a
 * redirect, a disabled feature's deep link — where a mocked router would assert the mock. It adds no
 * action host: the app's own layouts must provide one, as they do in production.
 */
export function renderAppAt(path: string, features: RahdarFeature[] = FEATURES) {
  const client = makeClient();
  const router = createAppRouter(client, features, createMemoryHistory({ initialEntries: [path] }));
  const result = render(<RouterProvider router={router} />, {
    wrapper: ({ children }) => <AppProviders client={client}>{children}</AppProviders>,
  });
  return { ...result, router, client };
}
