import { Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { ApiError } from '../api/request.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { readError } from '../../ui/errorReading.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { FocusHeading } from './FocusHeading.tsx';

/**
 * Per-route crash isolation — a failed view does not blank the whole shell
 * (frontend guide §2). The router hands over whatever was thrown, which need
 * not be an `Error`, and a `reset` that renders the route again.
 *
 * <p>A failed request is read by {@link ErrorState}, which names its cause and next step, with Retry when trying again
 * can help. Anything else is a defect in the view itself: its message, and a way to try again. Either way there is a
 * way out to the estate, which is the one action when nothing else can help (ADR-0270). Focus arrives on the heading.
 */
export function RouteError({ error, reset }: Readonly<{ error: unknown; reset?: () => void }>) {
  const message = (error instanceof Error ? error.message : String(error)).replace(/\.$/, '');
  // A secondary action when something else leads, the one filled action when nothing does.
  const estate = (leads: boolean) => (
    <Button component={Link} to="/" size="xs" variant={leads ? 'default' : 'filled'}>
      Go to the estate
    </Button>
  );
  return (
    <Page>
      <FocusHeading />
      <PageHeader title="This view failed to load" description="The rest of the console still works." />
      {error instanceof ApiError ? (
        <ErrorState error={error} onRetry={reset} actions={estate(Boolean(reset) && readError(error).retry)} />
      ) : (
        <EmptyState
          kind="empty"
          title="The view stopped unexpectedly"
          description={`${message}. Try again; if it happens again, send this message to an administrator.`}
          action={
            <>
              {reset ? (
                <Button size="xs" variant="filled" onClick={reset}>
                  Try again
                </Button>
              ) : null}
              {estate(Boolean(reset))}
            </>
          }
        />
      )}
    </Page>
  );
}
