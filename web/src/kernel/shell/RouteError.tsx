import { useEffect } from 'react';
import { Button } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { ApiError } from '../api/request.ts';
import { reportConsoleError } from '../errors/report.ts';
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
 * <p>One pattern for both kinds of failure: the cause and the next step, Retry as the page's one primary action when
 * trying again can help, the request id when the server gave one, and the way out to the estate (ADR-0270). A failed
 * request is read by {@link ErrorState}; anything else is a defect in the view, whose own message is for whoever
 * diagnoses it and sits behind a disclosure. Focus arrives on the heading.
 */
export function RouteError({ error, reset }: Readonly<{ error: unknown; reset?: () => void }>) {
  // A failed request was logged by the server; anything else is a defect of the view, reported once per error.
  useEffect(() => {
    reportConsoleError('ROUTE', error);
  }, [error]);
  const api = error instanceof ApiError;
  const retries = Boolean(reset) && (api ? readError(error).retry : true);
  // The way out is the one filled action only when nothing else can help.
  const estate = (
    <Button component={Link} to="/" size="xs" variant={retries ? 'default' : 'filled'}>
      Go to the estate
    </Button>
  );
  const message = error instanceof Error ? error.message : String(error);
  return (
    <Page>
      <FocusHeading />
      <PageHeader title="This view failed to load" description="The rest of the console still works." />
      {api ? (
        <ErrorState error={error} onRetry={reset} retryVariant="filled" actions={estate} />
      ) : (
        <ErrorState
          // The reading of a defect without its message: the message is the details, not the cause.
          error={new Error('')}
          onRetry={reset}
          retryVariant="filled"
          next="Retry. If it happens again, send the technical details to an administrator."
          details={message}
          actions={estate}
        />
      )}
    </Page>
  );
}
