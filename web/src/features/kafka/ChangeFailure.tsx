import { useEffect, useRef, type ReactNode } from 'react';
import { Button, Stack } from '@mantine/core';

import { CauseText } from './causeWords.tsx';
import { isOutcomeUnknown } from '../../ui/errorReading.tsx';
import { Notice } from '../../ui/Notice.tsx';
import type { ApiError } from '../../kernel/api/request.ts';
import classes from './ChangeFailure.module.css';

/** Who answered a refusal: the system the problem names, else the one the request was sent to. */
export type Refuser = 'Kafka Connect' | 'The Kafka cluster' | 'Rahdar';

const BROKER_SLUGS = /^(invalid-quota|quotas-unavailable|acls-unavailable|invalid-config|kafka-stale|read-only)$/;

/**
 * The system that refused, by the problem's type: a Connect problem names Kafka Connect, a broker one names the cluster, a
 * problem of Rahdar's own (a permission, a held request, a stale review) names Rahdar. A type that says nothing falls to
 * the system the change was sent to, so a failure is never put on the wrong one.
 */
export function refusedBy(error: ApiError, sentTo: Refuser): Refuser {
  // The server names it when it knows: `system` is "kafka-connect" or "kafka-broker".
  const system = error.problem.system;
  if (system === 'kafka-connect') return 'Kafka Connect';
  if (system === 'kafka-broker') return 'The Kafka cluster';
  const slug = error.type.split('/').pop() ?? '';
  if (/^connect/.test(slug)) return 'Kafka Connect';
  if (error.brokerErrorKind || BROKER_SLUGS.test(slug)) return 'The Kafka cluster';
  if (error.status === 401 || error.status === 403 || error.status === 412 || error.status === 429) return 'Rahdar';
  return sentTo;
}

/**
 * An outcome's headline in a dialog, with the way on beside it: it takes the focus and the view when it appears, so it is read
 * first at every width, whatever the dialog was scrolled to.
 */
export function OutcomeBanner({
  tone,
  title,
  onReviewAgain,
  children,
}: Readonly<{ tone: 'danger' | 'warning'; title: string; onReviewAgain?: () => void; children: ReactNode }>) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const banner = ref.current;
    banner?.scrollIntoView?.({ block: 'start' });
    banner?.focus({ preventScroll: true });
  }, []);
  return (
    <div ref={ref} tabIndex={-1} className={classes.banner}>
      <Notice tone={tone} title={title}>
        <Stack gap="xs" align="flex-start">
          <div>{children}</div>
          {onReviewAgain ? (
            <Button variant="default" size="xs" onClick={onReviewAgain}>
              Review again
            </Button>
          ) : null}
        </Stack>
      </Notice>
    </div>
  );
}

/** Whether an apply was refused because what was reviewed has moved on: a failed precondition, or the cluster's own stale answer. */
export function isStale(error: ApiError | null | undefined): boolean {
  return error?.status === 412 || error?.type?.split('/').pop() === 'kafka-stale';
}

/**
 * What a failed apply says in its dialog: who did not apply it, the cause in the system's own words, and that nothing ran.
 * A change that was sent and not confirmed may have run, so it says that instead.
 */
export function ChangeFailure({
  error,
  sentTo,
  onReviewAgain,
}: Readonly<{ error: ApiError; sentTo: Refuser; onReviewAgain: () => void }>) {
  if (isOutcomeUnknown(error)) {
    return (
      <OutcomeBanner
        tone="warning"
        title={`${refusedBy(error, sentTo)} did not confirm the change`}
        onReviewAgain={onReviewAgain}
      >
        <div>It may have happened. Review again to see what is there now.</div>
        <div>
          <CauseText raw={error.message} />
        </div>
      </OutcomeBanner>
    );
  }
  return (
    <OutcomeBanner
      tone="danger"
      title={`${refusedBy(error, sentTo)} did not apply the change`}
      onReviewAgain={onReviewAgain}
    >
      <div>
        <CauseText raw={error.message} />
      </div>
      <div>Nothing was changed.</div>
    </OutcomeBanner>
  );
}

/** What a stale review says in its dialog: what changed under it, that nothing was applied, and the way on. */
export function StaleBanner({ what, onReviewAgain }: Readonly<{ what: string; onReviewAgain: () => void }>) {
  return (
    <OutcomeBanner tone="warning" title={`The ${what} changed after you reviewed this`} onReviewAgain={onReviewAgain}>
      Nothing was applied.
    </OutcomeBanner>
  );
}
