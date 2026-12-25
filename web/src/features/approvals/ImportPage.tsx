import { useState } from 'react';
import { Button, Checkbox, FileButton, Group, Text } from '@mantine/core';
import { useNavigate } from '@tanstack/react-router';

import { problemSlug } from '../../kernel/approvals/api.ts';
import { AdminPage } from '../../kernel/shell/AdminPage.tsx';
import { useCan } from '../../kernel/auth/useCan.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { HoldToConfirm } from '../../ui/HoldToConfirm.tsx';
import { heldOf } from '../../ui/held.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { MANAGE, useDecider, useImportPolicies, useImportPreview, type ImportResult, type PolicyFile } from './api.ts';
import { grantColumns, importedColumns, routeColumns } from './importColumns.tsx';
import { Blocker, NotAllowed, PluginDecides } from './parts.tsx';
import classes from './Policies.module.css';
import { byAttention, deletedIn, importText, lacking, policies, readPolicyFile, sumOf } from './transfer.ts';

const IMPORT: ActionVerb = { verb: 'Import', past: 'Imported', progressive: 'Importing' };

/** A file as it was chosen: what it holds, or why it cannot be read. */
interface Chosen {
  name: string;
  file?: PolicyFile;
  problem?: string;
}

/** The channels in the file. When all are left out for one reason, as without a plugin, that is one sentence. */
function Channels({ routes }: Readonly<{ routes: ImportResult['notificationRoutes'] }>) {
  if (routes.length === 0) return null;
  const [first] = routes;
  const none = routes.every((route) => route.outcome === 'LEFT_OUT' && route.reason === first.reason);
  return (
    <Section title="Channels" headingLevel={3}>
      {none ? (
        <Text size="sm">None is taken. {first.reason}</Text>
      ) : (
        <DataTable
          variant="static"
          label="Channels in the file"
          columnsMenu={false}
          columns={routeColumns}
          data={routes}
          rowKey={(route) => `${route.channelId} ${route.outcome}`}
          empty={null}
        />
      )}
    </Section>
  );
}

/** What the import does, thing by thing, and the button that does it. */
function Review({ name, file, result }: Readonly<{ name: string; file: PolicyFile; result: ImportResult }>) {
  const navigate = useNavigate();
  const { can, loading } = useCan();
  const { status, plugin } = useDecider();
  const run = useImportPolicies();
  const [leaveOut, setLeaveOut] = useState(false);
  const [missing, setMissing] = useState(false);

  const deleted = deletedIn(file);
  const sum = sumOf(result, deleted);
  const { leftOut, changes } = sum;
  const reasons = loading ? [] : lacking(result, can);
  const nothing = !changes;
  const back = () => void navigate({ to: '/admin', search: { tab: 'approvals' } } as never);
  const failed = run.error && !heldOf(run.error) ? run.error : null;

  const send = () => {
    if (leftOut > 0 && !leaveOut) {
      setMissing(true);
      return;
    }
    const subject = sum.taken > 0 && sum.deleted === 0 ? policies(sum.taken) : `the policies in ${name}`;
    run.mutate(
      { file, leaveOutInvalid: leaveOut },
      {
        onSuccess: () => {
          notify.succeeded({ action: IMPORT, subject });
          back();
        },
        onError: (error) => {
          if (!heldOf(error)) return;
          notify.settle(error, { action: IMPORT, subject, cause: error.message, next: '', onHeld: back });
        },
      },
    );
  };

  const label = `Import ${importText(sum)}`.trim();
  // That it waits for the plugin is said above, before the file is chosen.
  let after: string | null = null;
  if (!plugin && status?.breakGlass) after = 'It is imported at once. Policies hold nothing while break-glass is on.';
  else if (!plugin && status?.enforcing) after = 'A second person must approve the import.';
  else if (!plugin && status) after = 'These are the first policies: from then on, some changes need a second person.';

  return (
    <>
      <Section title="Policies" headingLevel={3}>
        <DataTable
          variant="static"
          label="Policies in the file"
          columnsMenu={false}
          columns={importedColumns(deleted)}
          data={byAttention(result.policies, deleted)}
          rowKey={(policy) => `${policy.id} ${policy.name} ${policy.version}`}
          empty={<Text size="sm">The file holds no policy.</Text>}
        />
      </Section>
      {result.grants.length > 0 ? (
        <Section title="Roles" headingLevel={3}>
          <DataTable
            variant="static"
            label="Roles that get a permission"
            columnsMenu={false}
            columns={grantColumns}
            data={result.grants}
            rowKey={(grant) => `${grant.roleId} ${grant.permission}`}
            empty={null}
          />
        </Section>
      ) : null}
      <Channels routes={result.notificationRoutes} />

      <div className={classes.decide}>
        {nothing ? (
          <Text size="sm">
            {leftOut > 0 ? 'Nothing else in this file is new here.' : 'Everything in this file is here already.'}
          </Text>
        ) : (
          <>
            {leftOut > 0 ? (
              <Checkbox
                checked={leaveOut}
                onChange={(event) => {
                  setLeaveOut(event.currentTarget.checked);
                  setMissing(false);
                }}
                label={
                  leftOut === 1
                    ? 'Leave out the policy that cannot be taken'
                    : `Leave out the ${policies(leftOut)} that cannot be taken`
                }
                error={missing ? 'Tick this, or correct the file and choose it again.' : undefined}
              />
            ) : null}
            {reasons.length > 0 ? (
              <Notice tone="warning" title="You cannot import this file">
                {reasons.join(' ')} An administrator can grant it.
              </Notice>
            ) : null}
            {after && reasons.length === 0 ? <Text size="sm">{after}</Text> : null}
            {failed ? <ImportFailure error={failed} onRetry={send} /> : null}
          </>
        )}
        {/* A file can delete a policy, and that is confirmed by holding, as anywhere. */}
        {!nothing && sum.deleted > 0 ? (
          <div className={classes.hold}>
            <HoldToConfirm label={label} loading={run.isPending} disabled={reasons.length > 0} onConfirm={send} />
          </div>
        ) : null}
        <Group gap="xs">
          {nothing || sum.deleted > 0 ? null : (
            <Button onClick={send} loading={run.isPending} disabled={reasons.length > 0}>
              {label}
            </Button>
          )}
          <Button variant="default" onClick={back}>
            {nothing ? 'Back to policies' : 'Cancel'}
          </Button>
        </Group>
      </div>
    </>
  );
}

function ImportFailure({ error, onRetry }: Readonly<{ error: Error; onRetry: () => void }>) {
  if (problemSlug(error) === 'stale-preview') {
    return (
      <Notice tone="warning" title="The policies changed meanwhile">
        Nothing was imported. Choose the file again to see what it does now.
      </Notice>
    );
  }
  return <Blocker error={error} onRetry={onRetry} />;
}

/** Administration, Approvals, Import: choose a file, see what it does to each policy, role and channel, then import it. */
export function ImportPage() {
  const { can, loading } = useCan();
  const { plugin } = useDecider();
  const [chosen, setChosen] = useState<Chosen>();
  const [times, setTimes] = useState(0);
  const preview = useImportPreview(chosen?.file, plugin);

  const choose = (picked: File | null) => {
    if (!picked) return;
    void picked.text().then(
      (text) => {
        const read = readPolicyFile(text);
        setChosen({ name: picked.name, ...(typeof read === 'string' ? { problem: read } : { file: read }) });
        setTimes((n) => n + 1);
      },
      () => setChosen({ name: picked.name, problem: 'The browser could not read it. Choose it again.' }),
    );
  };

  return (
    <AdminPage section="approvals" title="Import policies">
      <Text size="sm" c="dimmed">
        Nothing changes until you have seen what the file does.
      </Text>
      {!loading && !can(MANAGE) ? (
        <NotAllowed />
      ) : (
        <>
          {plugin ? <PluginDecides plugin={plugin} importing /> : null}
          <Group gap="sm">
            {/* Mounted anew each time, so the same file can be chosen again once it is corrected. */}
            <FileButton key={times} onChange={choose} accept=".json,application/json">
              {(props) => (
                <Button {...props} variant={chosen ? 'default' : 'filled'}>
                  {chosen ? 'Choose another file…' : 'Choose a file…'}
                </Button>
              )}
            </FileButton>
            {chosen ? <Text size="sm">{chosen.name}</Text> : null}
          </Group>
          <div role="status" aria-live="polite" className={classes.fields}>
            {chosen?.problem ? (
              <Notice tone="danger" title="This file cannot be read">
                {chosen.problem}
              </Notice>
            ) : null}
            {chosen?.file && preview.isPending ? (
              <LoadingState label="Checking what the file does" blockSize="12rem" />
            ) : null}
          </div>
          {preview.isError ? <ErrorState error={preview.error} onRetry={() => void preview.refetch()} /> : null}
          {chosen?.file && preview.data ? (
            <Review key={times} name={chosen.name} file={chosen.file} result={preview.data} />
          ) : null}
        </>
      )}
    </AdminPage>
  );
}
