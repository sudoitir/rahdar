import { useState } from 'react';
import { Anchor, Button, Group } from '@mantine/core';
import { Link, useParams } from '@tanstack/react-router';

import { GateNotices } from '../../kernel/approvals/GateNotices.tsx';
import { waitLabel } from '../../kernel/approvals/words.ts';
import type { ApiError } from '../../kernel/api/request.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { useServerNow } from '../../kernel/time/time.ts';
import { DescriptionList } from '../../ui/DescriptionList.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { operationPath } from '../../ui/held.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import { Section } from '../../ui/Section.tsx';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import {
  MANAGE,
  useDecider,
  usePendingChanges,
  usePlaces,
  usePolicyVersions,
  type PendingChange,
  type Places,
  type Policy,
} from './api.ts';
import { policyPath } from './columns.tsx';
import { DeletePolicy } from './DeletePolicy.tsx';
import { AllPolicies, NotAllowed, PluginDecides } from './parts.tsx';
import { gaps, draftOf, sizeText, whatText, whereText } from './policy.ts';
import { PolicyHistory } from './PolicyHistory.tsx';

/** A change of this policy that waits: until it is approved, what the page shows is what holds. */
function WaitingChange({ change }: Readonly<{ change: PendingChange }>) {
  const now = useServerNow(30_000);
  const deletes = change.type === 'approval-policy.delete';
  return (
    <Notice
      tone="info"
      title={deletes ? 'Its deletion waits for a second person' : 'A change waits for a second person'}
      action={
        <Button component={Link} to={operationPath(change.requestId)} variant="default" size="xs">
          View request
        </Button>
      }
    >
      Asked by {change.requestedBy}, <Ago at={change.requestedAt} now={now} />. Until then it holds as below.
    </Notice>
  );
}

function facts(policy: Policy, places: Places) {
  const missing = gaps(draftOf(policy), places);
  return [
    { term: 'Holds', value: whatText(policy, Number.POSITIVE_INFINITY) },
    { term: 'Where', value: whereText(policy, places), hint: missing.length > 0 ? missing.join(' ') : undefined },
    {
      term: 'Size',
      value: sizeText(policy),
      hint: policy.minCount > 0 ? 'Anything not counted in messages is held whatever its size.' : undefined,
    },
    { term: 'Waits at most', value: waitLabel(policy.ttlSeconds) },
    { term: 'May grow by', value: `${policy.tolerancePct}%` },
    { term: 'Second factor', value: policy.mfaRequired ? 'Required to approve' : 'Not required' },
  ];
}

/** One policy: what it holds, how a request is decided, and every version of it. */
export function PolicyPage() {
  const { policyId } = useParams({ strict: false }) as { policyId: string };
  const { can, loading } = useCan();
  const allowed = !loading && can(MANAGE);
  const query = usePolicyVersions(policyId, allowed);
  const pending = usePendingChanges(allowed);
  const places = usePlaces();
  const { plugin } = useDecider();
  const now = useServerNow(30_000);
  const [deleting, setDeleting] = useState(false);
  const versions = query.data?.pages.flatMap((page) => page.data) ?? [];
  const policy = versions[0];

  if (!policy) {
    const gone = query.isError && (query.error as ApiError).status === 404;
    return (
      <Page>
        <PageHeader title="Approval policy" parent={<AllPolicies />} />
        {!loading && !allowed ? <NotAllowed /> : null}
        {(loading || allowed) && query.isPending ? (
          <LoadingState label="Loading the policy" blockSize="24rem" />
        ) : null}
        {gone ? (
          <EmptyState
            kind="empty"
            title="There is no such policy"
            description="Check the address, or choose one from the list."
          />
        ) : null}
        {query.isError && !gone ? (
          <ErrorState error={query.error} onRetry={() => void query.refetch()} />
        ) : null}
      </Page>
    );
  }

  const change = pending.data?.find((waiting) => waiting.policyId === policyId);
  return (
    <Page>
      <PageHeader
        title={policy.name}
        parent={<AllPolicies />}
        meta={
          <>
            {policy.deleted ? <StatusBadge>Deleted</StatusBadge> : null}
            <span>
              Version {policy.version}, by {policy.changedBy}, <Ago at={policy.changedAt} now={now} />
            </span>
          </>
        }
        actions={
          policy.deleted ? null : (
            <Group gap="xs">
              <Button component={Link} to={`${policyPath(policyId)}/edit`} variant="default">
                Edit
              </Button>
              <Button variant="danger" onClick={() => setDeleting(true)}>
                Delete…
              </Button>
            </Group>
          )
        }
      />
      <GateNotices />
      {plugin ? <PluginDecides plugin={plugin} /> : null}
      {query.isError ? (
        <Notice
          tone="warning"
          title="This policy could not be refreshed"
          action={
            <Button variant="default" size="xs" onClick={() => void query.refetch()}>
              Retry
            </Button>
          }
        >
          It may have changed since.
        </Notice>
      ) : null}
      {pending.isError ? (
        <Notice tone="warning" title="Waiting changes could not be read">
          A change of this policy may wait for approval.{' '}
          <Anchor component="button" type="button" size="sm" onClick={() => void pending.refetch()}>
            Retry
          </Anchor>
        </Notice>
      ) : null}
      {change ? <WaitingChange change={change} /> : null}
      <Section title={policy.deleted ? 'What it held' : 'What it holds'}>
        <DescriptionList items={facts(policy, places)} />
      </Section>
      <PolicyHistory
        versions={versions}
        places={places}
        more={
          query.hasNextPage
            ? { load: () => void query.fetchNextPage(), loading: query.isFetchingNextPage }
            : undefined
        }
      />
      {policy.deleted ? null : <DeletePolicy policy={policy} opened={deleting} onClose={() => setDeleting(false)} />}
    </Page>
  );
}
