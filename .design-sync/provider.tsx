import { MantineProvider } from '@mantine/core';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import type { ReactNode } from 'react';

import '@fontsource-variable/atkinson-hyperlegible-next/index.css';
import '@fontsource-variable/atkinson-hyperlegible-mono/index.css';
import '@mantine/core/styles.css';
import '../web/src/theme.css';
import { cssVariablesResolver, theme } from '../web/src/theme.ts';

const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } });

/** Wraps a design in the Rahdar theme: Mantine with Rahdar's tokens, plus a query client. */
export function RahdarProvider({ children }: { children?: ReactNode }) {
  return (
    <MantineProvider theme={theme} cssVariablesResolver={cssVariablesResolver} defaultColorScheme="light">
      <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>
    </MantineProvider>
  );
}

// The Mantine primitives Rahdar's screens are built from, so a design composes them inside the same provider.
export {
  ActionIcon, Anchor, Badge, Box, Button, Checkbox, Code, Group, NumberInput, Paper, PasswordInput,
  Select, SimpleGrid, Stack, Switch, Text, TextInput, Title, Tooltip,
} from '@mantine/core';
