import { useState, type ReactNode } from 'react';
import { Anchor } from '@mantine/core';
import { Link, useParams, useSearch } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { GateNotices } from '../../kernel/approvals/GateNotices.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { Page } from '../../ui/Page.tsx';
import { PageHeader } from '../../ui/PageHeader.tsx';
import {
  MANAGE,
  useDecider,
  useGatedTypes,
  usePlaces,
  usePolicies,
  usePolicyVersions,
  type Places,
  type Policy,
} from './api.ts';
import { policyPath } from './columns.tsx';
import { AllPolicies, NotAllowed, PluginDecides } from './parts.tsx';
import { draftOf, EMPTY, freeName, templates } from './policy.ts';
import { PolicyForm } from './PolicyForm.tsx';

function FormPage({ title, children }: Readonly<{ title: string; children: ReactNode }>) {
  const { plugin } = useDecider();
  return (
    <Page>
      <PageHeader title={title} parent={<AllPolicies />} />
      <GateNotices />
      {plugin ? <PluginDecides plugin={plugin} /> : null}
      {children}
    </Page>
  );
}

const Loading = () => <LoadingState label="Loading the policy" blockSize="32rem" />;

/** A new policy, empty or started from a ready-made one. */
export function NewPolicyPage() {
  const { from } = useSearch({ strict: false }) as { from?: string };
  const { can, loading } = useCan();
  const { plugin, gate } = useDecider();
  const policies = usePolicies(!loading && can(MANAGE));
  const places = usePlaces();
  const types = useGatedTypes();

  let body: ReactNode;
  if (!loading && !can(MANAGE)) body = <NotAllowed />;
  // The page says who decides; a policy written now would hold nothing, and the server refuses it.
  else if (plugin) body = null;
  else if (policies.isError) body = <ErrorState error={policies.error} onRetry={() => void policies.refetch()} />;
  // A ready-made policy names an environment and actions, so the form waits for both.
  else if (policies.isPending || gate.isPending || places.loading || types.isPending) body = <Loading />;
  else {
    const taken = policies.data.map((policy) => policy.name);
    const draft = templates(places, types.data).find((template) => template.id === from)?.draft ?? EMPTY;
    const start = draft.name ? { ...draft, name: freeName(draft.name, taken) } : draft;
    body = <PolicyForm key={from ?? ''} start={start} taken={taken} places={places} />;
  }
  return <FormPage title="New policy">{body}</FormPage>;
}

/** The form over the version it opened with; a later one is offered, never put under what somebody is typing. */
function Edit({ latest, taken, places }: Readonly<{ latest: Policy; taken: string[]; places: Places }>) {
  const [base, setBase] = useState(latest);
  return (
    <PolicyForm
      key={base.version}
      start={draftOf(base)}
      base={base}
      newer={latest.version > base.version ? latest : undefined}
      onReload={() => setBase(latest)}
      taken={taken}
      places={places}
    />
  );
}

/** Changes a policy, which adds a version to it. */
export function EditPolicyPage() {
  const { policyId } = useParams({ strict: false }) as { policyId: string };
  const { can, loading } = useCan();
  const allowed = !loading && can(MANAGE);
  const versions = usePolicyVersions(policyId, allowed);
  const policies = usePolicies(allowed);
  const places = usePlaces();
  const latest = versions.data?.pages[0]?.data[0];

  let body: ReactNode;
  if (!loading && !can(MANAGE)) body = <NotAllowed />;
  else if (versions.isError && !latest) {
    body = <ErrorState error={versions.error} onRetry={() => void versions.refetch()} />;
  } else if (policies.isError && !policies.data) {
    body = <ErrorState error={policies.error} onRetry={() => void policies.refetch()} />;
  } else if (!latest || !policies.data || places.loading) body = <Loading />;
  else if (latest.deleted) {
    body = (
      <Notice tone="neutral" title="This policy was deleted">
        <Anchor component={Link} to={policyPath(policyId)} size="sm">
          Read its history
        </Anchor>
      </Notice>
    );
  } else {
    const taken = policies.data.filter((policy) => policy.id !== policyId).map((policy) => policy.name);
    body = <Edit key={policyId} latest={latest} taken={taken} places={places} />;
  }
  return <FormPage title={latest ? `Edit ${latest.name}` : 'Edit policy'}>{body}</FormPage>;
}
