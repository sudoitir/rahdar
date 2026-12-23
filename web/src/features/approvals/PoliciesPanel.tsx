import { Anchor, Button, Group, Text } from '@mantine/core';
import { Link } from '@tanstack/react-router';

import type { GateStatus } from '../../kernel/approvals/api.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { useServerNow } from '../../kernel/time/time.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { operationPath } from '../../ui/held.ts';
import { Row, Rows } from '../../ui/ListRows.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import {
  MANAGE,
  useDecider,
  useHandOver,
  usePendingChanges,
  usePlaces,
  usePolicies,
  type PendingChange,
} from './api.ts';
import { policyColumns } from './columns.tsx';
import { ExportPolicies } from './ExportPolicies.tsx';
import { WaitingHandOver } from './HandOver.tsx';
import { NotAllowed, PluginDecides } from './parts.tsx';
import classes from './Policies.module.css';
import { SetupState } from './SetupState.tsx';

/** Whether changes wait for a second person here, and who that can be: the first thing to know. */
function Lead({ status }: Readonly<{ status: GateStatus }>) {
  const { can } = useCan();
  if (!status.enforcing) return null;
  const people = status.approvers === 1 ? '1 person' : `${status.approvers} people`;
  return (
    <p className={classes.lead}>
      Some changes need a second person.{' '}
      <span className={classes.leadMore}>
        {can('user:admin') ? (
          <Anchor component={Link} to="/admin" search={{ tab: 'roles' } as never} inherit>
            {people}
          </Anchor>
        ) : (
          people
        )}{' '}
        can approve on every cluster.
      </span>
    </p>
  );
}

/** New policies that wait for a second person: they are in no table until somebody approves them. */
function WaitingPolicies({ changes }: Readonly<{ changes: PendingChange[] }>) {
  const now = useServerNow(30_000);
  if (changes.length === 0) return null;
  return (
    <Section title="Waiting for a second person" headingLevel={3}>
      <Rows label="New policies waiting for a second person">
        {changes.map((change) => (
          <Row
            key={change.requestId}
            title={<Text size="sm">{change.summary}</Text>}
            facts={
              <>
                Asked by {change.requestedBy}, <Ago at={change.requestedAt} now={now} />
              </>
            }
            action={
              <Button
                component={Link}
                to={operationPath(change.requestId)}
                variant="default"
                size="xs"
                aria-label={`View request: ${change.summary}`}
              >
                View request
              </Button>
            }
          />
        ))}
      </Rows>
    </Section>
  );
}

/** Administration, Approvals: which changes need a second person, and who that can be. */
export function PoliciesPanel() {
  const { can, loading } = useCan();
  const allowed = loading || can(MANAGE);
  const mayRead = !loading && allowed;
  const { status, gate, plugin } = useDecider();
  const policies = usePolicies(mayRead);
  const pending = usePendingChanges(mayRead);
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
      columns={policyColumns(places, waiting)}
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
      {status && !plugin ? <Lead status={status} /> : null}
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
      <WaitingPolicies changes={changes.filter((change) => !change.policyId)} />
      {waitingHere ? <WaitingHandOver waiting={waitingHere} here={policies.data ?? []} /> : null}
      {none && !plugin ? <SetupState approvers={status?.policyApprovers} /> : null}
      {allowed && !none && !waitingHere ? table : null}
      {/* Beside those that wait, these need a name of their own. */}
      {allowed && !none && waitingHere ? (
        <Section title="Policies here" headingLevel={3}>
          {table}
        </Section>
      ) : null}
    </Section>
  );
}
