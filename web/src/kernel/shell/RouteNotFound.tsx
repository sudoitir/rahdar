import { Button, Code } from '@mantine/core';
import { Link, useRouterState } from '@tanstack/react-router';

import { branding } from '../../branding.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { FocusHeading } from './FocusHeading.tsx';

/**
 * An address no route matches: says which address that was, that a cluster's pages open from that cluster, and
 * leads back to the estate, instead of the router's bare default (ADR-0270). The address is shown as typed.
 */
export function RouteNotFound() {
  const path = useRouterState({ select: (s) => s.location.pathname });
  return (
    <Page>
      <FocusHeading />
      <PageHeader
        title="Page not found"
        description={
          <>
            Nothing in {branding.productName} is at <Code>{path}</Code>.
          </>
        }
      />
      <EmptyState
        kind="empty"
        title="Check the address"
        description="A cluster's pages open from that cluster: choose it in the switcher in the header, or start from the estate."
        action={
          <Button component={Link} to="/" size="xs">
            Go to the estate
          </Button>
        }
      />
    </Page>
  );
}
