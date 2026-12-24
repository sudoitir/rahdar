import { Button, Group } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useActivity, useApprovers } from '../../kernel/approvals/interim.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { MANAGE, useDecider, useHandOver, usePendingChanges, usePlaces, usePolicies } from './api.ts';
import { policyColumns } from './columns.tsx';
import { ExportPolicies } from './ExportPolicies.tsx';
import { WaitingHandOver } from './HandOver.tsx';
import { NotAllowed, PluginDecides } from './parts.tsx';
import classes from './Policies.module.css';
import { Approvers, Standing, useWaiting, Waiting } from './Overview.tsx';
import { WithSide } from '../../ui/WithSide.tsx';
import { SetupState } from './SetupState.tsx';

/** Administration, Approvals: which changes need a second person, and who that can be. */
export function PoliciesPanel() {
  const { can, loading } = useCan();
  const allowed = loading || can(MANAGE);
  const mayRead = !loading && allowed;
  const { status, gate, plugin } = useDecider();
  const policies = usePolicies(mayRead);
  const pending = usePendingChanges(mayRead);
  const requests = useWaiting();
  const activity = useActivity();
  const approvers = useApprovers();
  const places = usePlaces();
  const changes = pending.data ?? [];
  const waiting = new Map(changes.flatMap((change) => (change.policyId ? [[change.policyId, change] as const] : [])));
  const none = policies.data?.length === 0;
  const waitingHere = useHandOver(mayRead ? plugin : undefined);

  const verdict = permissionGate(allowed, MANAGE, { loading, scope: 'installation' });
  const create = (
    <PermissionGate verdict={verdict} what="creating a policy">
      {allowed ? (
        <Button component={Link} to="/admin/approvals/new" size="xs">
          New policy
        </Button>
      ) : (
        <Button size="xs" disabled>
          New policy
        </Button>
      )}
    </PermissionGate>
  );

  const table = (
    <DataTable
      variant="static"
      label="Approval policies"
      columnsMenu={false}
      columns={policyColumns(places, waiting, activity)}
      data={policies.data ?? []}
      rowKey={(policy) => policy.id}
      loading={policies.isPending}
      error={
        policies.isError ? <ErrorState error={policies.error} onRetry={() => void policies.refetch()} /> : undefined
      }
      empty={null}
    />
  );

  return (
    <Section
      title="Approvals"
      actions={
        <Group gap="xs">
          {mayRead ? (
            <Button component={Link} to="/admin/approvals/import" variant="default" size="xs">
              Import from a file
            </Button>
          ) : null}
          {mayRead && policies.data && !none ? <ExportPolicies /> : null}
          {/* With no policy yet, the ways to make one are the page. */}
          {plugin || (allowed && (none || (policies.isPending && !status?.enforcing))) ? null : create}
        </Group>
      }
    >
      {gate.isError ? <ErrorState variant="inline" error={gate.error} onRetry={() => void gate.refetch()} /> : null}
      {status?.armed && !status.providerId ? (
        <Notice tone="warning" title="The policies cannot be read now">
          Changes that may need approval are refused until they can.
        </Notice>
      ) : null}
      {plugin ? <PluginDecides plugin={plugin} /> : null}
      {status && !plugin ? <Standing status={status} waiting={requests} activity={activity} /> : null}
      {allowed ? null : <NotAllowed />}
      {pending.isError ? (
        <Notice
          tone="warning"
          title="Waiting changes could not be read"
          action={
            <Button variant="default" size="xs" onClick={() => void pending.refetch()}>
              Retry
            </Button>
          }
        >
          A policy below may have a change that waits for approval.
        </Notice>
      ) : null}
      {status?.enforcing && !plugin ? (
        <div className={classes.contained}>
          <WithSide sideLabel="Who can approve" side={approvers ? <Approvers people={approvers} /> : null}>
            <Waiting requests={requests} approvers={approvers} />
          </WithSide>
        </div>
      ) : null}
      {waitingHere ? <WaitingHandOver waiting={waitingHere} here={policies.data ?? []} /> : null}
      {none && !plugin ? <SetupState approvers={status?.policyApprovers} /> : null}
      {allowed && !none && !waitingHere ? (
        <Section title="Policies" headingLevel={3}>
          {table}
        </Section>
      ) : null}
      {/* Beside those that wait, these need a name of their own. */}
      {allowed && !none && waitingHere ? (
        <Section title="Policies here" headingLevel={3}>
          {table}
        </Section>
      ) : null}
    </Section>
  );
}
