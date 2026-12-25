import { Button, Group } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import { useCan } from '../../kernel/auth/useCan.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import {
  MANAGE,
  useActivity,
  useDecider,
  useHandOver,
  usePendingChanges,
  usePlaces,
  usePolicies,
  useWaiting,
  type Policy,
} from './api.ts';
import { policyColumns } from './columns.tsx';
import { ExportPolicies } from './ExportPolicies.tsx';
import { WaitingHandOver } from './HandOver.tsx';
import { NotAllowed, PluginDecides } from './parts.tsx';
import classes from './Policies.module.css';
import { Coverage } from './Coverage.tsx';
import { Approvers, Lately, Standing, Waiting, type Waits } from './Overview.tsx';
import { WithSide } from '../../ui/WithSide.tsx';
import { SetupState } from './SetupState.tsx';

/** The map once all that it is worked out from was read; what is missing is said instead of left out of it. */
function CoverageOf({ policies }: Readonly<{ policies?: readonly Policy[] }>) {
  const places = usePlaces();
  if (places.error) return <ErrorState error={places.error} onRetry={places.retry} />;
  if (!policies || places.loading) return <LoadingState label="Loading what waits" blockSize="20rem" />;
  if (places.forbidden) {
    return (
      <Notice tone="neutral" title="You cannot see the environments">
        Showing what waits in each needs the environment:read permission.
      </Notice>
    );
  }
  return <Coverage policies={policies} places={places} />;
}

/** Administration, Approvals: which changes need a second person, and who that can be. */
export function PoliciesPanel() {
  const { can, loading } = useCan();
  const allowed = loading || can(MANAGE);
  const mayRead = !loading && allowed;
  const { status, gate, plugin } = useDecider();
  const policies = usePolicies(mayRead);
  const pending = usePendingChanges(mayRead);
  const seen = useWaiting();
  const counts = useActivity(mayRead && !plugin);
  const activity = counts.data;
  const changes = pending.data ?? [];
  // Whoever manages policies sees what is asked of them, also without the permission to decide.
  const requests: Waits[] = [
    ...seen.rows,
    ...changes
      .filter((change) => !seen.rows.some(({ id }) => id === change.requestId))
      .map(({ requestId, requestedBy, ...change }) => ({ ...change, id: requestId, requesterUsername: requestedBy })),
  ].sort((a, b) => Date.parse(a.expiresAt) - Date.parse(b.expiresAt));
  const waiting = new Map(changes.flatMap((change) => (change.policyId ? [[change.policyId, change] as const] : [])));
  const none = policies.data?.length === 0;
  const waitingHere = useHandOver(mayRead ? plugin : undefined);

  const beside = allowed && !none && !plugin;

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
      columns={policyColumns(waiting, activity)}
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
      {status?.armed && !status.providerId && !status.breakGlass ? (
        <Notice tone="warning" title="The policies cannot be read now">
          Changes that may need approval are refused until they can.
        </Notice>
      ) : null}
      {plugin ? <PluginDecides plugin={plugin} /> : null}
      {status && !plugin ? (
        <Standing
          status={status}
          waiting={requests}
          known={!seen.loading && !seen.error && !pending.isError}
          activity={activity}
        />
      ) : null}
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
      {seen.error && status?.enforcing && !plugin ? <ErrorState error={seen.error} onRetry={seen.retry} /> : null}
      {status?.enforcing && !plugin ? <Waiting requests={requests} activity={activity} /> : null}
      {waitingHere ? <WaitingHandOver waiting={waitingHere} here={policies.data ?? []} /> : null}
      {none && !plugin ? <SetupState approvers={status?.policyApprovers} breakGlass={status?.breakGlass} /> : null}
      {beside ? (
        <div className={classes.contained}>
          <WithSide
            sideLabel="Who can approve, and the last 30 days"
            side={
              <div className={classes.sides}>
                {activity ? (
                  <>
                    <Approvers activity={activity} />
                    <Lately activity={activity} />
                  </>
                ) : counts.error ? (
                  <ErrorState error={counts.error} onRetry={() => void counts.refetch()} />
                ) : (
                  <LoadingState label="Loading who can approve" blockSize="12rem" />
                )}
              </div>
            }
          >
            {/* Only where the policies decide, and only from all of them: the table says when they cannot be read.
                Break-glass lets every change through, though the policies are still what decides. */}
            {status?.enforcing && !status.breakGlass && (policies.data || policies.isPending) ? (
              <Section title="What waits for a second person" headingLevel={3}>
                <CoverageOf policies={policies.data} />
              </Section>
            ) : null}
            <Section title="Policies" headingLevel={3}>
              {table}
            </Section>
          </WithSide>
        </div>
      ) : null}
      {/* While a plugin decides they hold nothing, and beside those that wait they need a name of their own. */}
      {allowed && !none && plugin ? (
        <Section title="Policies here" headingLevel={3}>
          {table}
        </Section>
      ) : null}
    </Section>
  );
}
