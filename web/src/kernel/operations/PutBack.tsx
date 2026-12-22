import { useState } from 'react';
import { Button, Stack, Text } from '@mantine/core';
import { useNavigate } from '@tanstack/react-router';

import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { heldOf, operationPath } from '../../ui/held.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Notice } from '../../ui/Notice.tsx';
import { ChangeRows } from '../approvals/ChangeRows.tsx';
import { effectLabel } from '../approvals/words.ts';
import { usePreviewOperation, useRunOperation, type OperationPlan, type OperationWayBack } from './api.ts';

const PUT_BACK: ActionVerb = { verb: 'Put back', past: 'Put back', progressive: 'Putting back' };

/**
 * Puts back what an operation changed, with another operation that is previewed first: what it would do now may differ
 * from what was changed then. It runs, or is sent for approval, like any other change.
 */
export function PutBack({ wayBack, summary }: Readonly<{ wayBack: OperationWayBack; summary: string }>) {
  const navigate = useNavigate();
  const preview = usePreviewOperation();
  const run = useRunOperation();
  const [plan, setPlan] = useState<OperationPlan | null>(null);
  const { type, input } = wayBack;

  if (!type || !input) {
    return <Text size="sm">{wayBack.note ?? 'Nothing of it can be put back.'}</Text>;
  }

  const read = () => {
    run.reset();
    // A plan that could not be read again is not shown as if it had been.
    preview.mutate({ type, input }, { onSuccess: setPlan, onError: () => setPlan(null) });
  };
  const close = () => {
    setPlan(null);
    preview.reset();
    run.reset();
  };
  const confirm = () => {
    if (!plan) return;
    run.mutate(
      { type, input, etag: plan.etag },
      {
        onSuccess: (done) => {
          close();
          void navigate({ to: operationPath(done.operation.id) });
        },
        onError: (error) => {
          const held = heldOf(error);
          if (!held) return;
          close();
          notify.settle(error, { action: PUT_BACK, subject: summary, cause: error.message, next: 'Try again.' });
          void navigate({ to: operationPath(held.id) });
        },
      },
    );
  };
  const stale = run.error?.status === 412;

  return (
    <Stack gap="sm" align="flex-start">
      {wayBack.note ? <Text size="sm">{wayBack.note}</Text> : null}
      <Button variant="default" size="xs" loading={preview.isPending && plan === null} onClick={read}>
        Put it back…
      </Button>
      {preview.isError && plan === null ? <ErrorState variant="inline" error={preview.error} onRetry={read} /> : null}
      <ConfirmDialog
        opened={plan !== null}
        onClose={close}
        title="Put it back"
        tone={plan?.traits.includes('DESTRUCTIVE') ? 'danger' : 'default'}
        confirmLabel={plan?.outcome === 'HOLD' ? 'Request approval' : 'Put back'}
        pending={run.isPending}
        blocked={preview.isPending ? 'Reading it again…' : blockedBy(plan, stale)}
        reviewAgain={stale ? read : undefined}
        onConfirm={confirm}
        consequence={plan ? <Plan plan={plan} failure={stale || heldOf(run.error) ? null : run.error} /> : null}
      />
    </Stack>
  );
}

function blockedBy(plan: OperationPlan | null, stale: boolean): string | undefined {
  if (stale) return 'It changed since this was read.';
  if (plan?.outcome === 'DENY') return plan.reason ?? 'A policy does not allow it.';
  return undefined;
}

function Plan({ plan, failure }: Readonly<{ plan: OperationPlan; failure: Error | null }>) {
  return (
    <Stack gap="sm">
      <Text size="sm">{plan.summary}.</Text>
      <ChangeRows display={plan.display} />
      <Text size="sm">Affects {effectLabel(plan.effect)}.</Text>
      {plan.effect.detail ? <Text size="sm">{plan.effect.detail}</Text> : null}
      {plan.outcome === 'HOLD' ? (
        <Notice tone="info" title="Needs approval">
          It runs once a second person approves it.
        </Notice>
      ) : null}
      {failure ? <ErrorState variant="inline" error={failure} /> : null}
    </Stack>
  );
}
