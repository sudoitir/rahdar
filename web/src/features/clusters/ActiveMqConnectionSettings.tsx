import { useState } from 'react';
import { Button, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { ApiError } from '../../kernel/api/request.ts';
import { useUnsavedSection } from '../../kernel/shell/SectionNav.tsx';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import {
  activeMqFieldPath,
  activeMqFieldsOf,
  activeMqProblems,
  activeMqUpdate,
  secretRequired,
  type ActiveMqFields,
} from './activemqConnection.ts';
import { ActiveMqConnectionFields } from './ActiveMqConnectionFields.tsx';
import {
  useCheckConnectionEdit,
  useUpdateConnection,
  type ActiveMqConnectionDetail,
  type ClusterDetail,
  type UpdateClusterRequest,
} from './api.ts';
import classes from './Clusters.module.css';
import { checkPassed, twoServing } from './connectionCheck.ts';
import { ConnectionCheckPanel } from './ConnectionCheckPanel.tsx';

const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };

interface Fields extends ActiveMqFields {
  name: string;
  description: string;
}

/**
 * The connection of a registered ActiveMQ Classic cluster, edited with the fields registration uses. A change is
 * checked first, node by node, with nothing saved; saving is offered once the check of exactly these values passed
 * and no two nodes serve. A password left empty keeps the stored one, except where the connection now goes somewhere
 * new or as someone else: then it is asked for again, because a stored password is never sent there.
 */
export function ActiveMqConnectionForm({
  cluster,
  stored,
}: Readonly<{ cluster: ClusterDetail; stored: ActiveMqConnectionDetail }>) {
  const check = useCheckConnectionEdit(cluster.id);
  const update = useUpdateConnection(cluster.id);
  const [checkedFor, setCheckedFor] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);

  const form = useForm<Fields>({
    initialValues: { ...activeMqFieldsOf(stored), name: cluster.name, description: cluster.description ?? '' },
    validateInputOnBlur: true,
    validate: (values) => ({
      ...activeMqProblems(values, stored),
      ...(values.name.trim() ? {} : { name: 'Enter a name.' }),
    }),
  });
  useUnsavedSection(form.isDirty());
  const f = form.values;

  const request: UpdateClusterRequest = {
    name: f.name.trim(),
    description: f.description,
    connection: activeMqUpdate(f),
  };
  const signature = JSON.stringify(request);
  const checkedThis = checkedFor === signature;
  const result = check.data;
  // The cluster being edited is not "another cluster" to itself.
  const passed =
    checkedThis &&
    result !== undefined &&
    checkPassed({
      ...result,
      alreadyRegistered: result.alreadyRegistered?.id === cluster.id ? null : result.alreadyRegistered,
    });
  const credentials = secretRequired(f, stored) || f.password !== '';

  function reason(): string | null {
    if (passed) return null;
    if (check.isPending) return 'Checking the connection…';
    if (checkedThis && result && twoServing(result)) {
      return 'Two nodes both serve this store. Stop one of them, then check again.';
    }
    if (result && checkedThis) return 'The check did not pass. Fix what it reports above, then check again.';
    if (result) return 'Check again: the values changed since the last check.';
    return 'Check the connection before saving.';
  }
  const blocked = reason();

  /** An address the endpoint policy refused goes on the field the server named. */
  function showOnField(error: unknown): boolean {
    if (!(error instanceof ApiError) || !error.type.endsWith('/endpoint-refused')) return false;
    const { field } = error.problem;
    const path = typeof field === 'string' ? activeMqFieldPath(field) : null;
    if (!path) return false;
    form.setFieldError(path, error.message);
    return true;
  }

  const runCheck = form.onSubmit(() => {
    update.reset();
    setCheckedFor(signature);
    check.mutate(request, { onError: showOnField });
  }, focusFirstInvalid(form.getInputNode));

  function save() {
    update.mutate(request, {
      onSuccess: () => {
        notify.succeeded({ action: SAVE, subject: `the connection of ${cluster.name}` });
        form.setFieldValue('password', '');
        form.resetDirty();
        check.reset();
        setCheckedFor(null);
        setConfirming(false);
      },
      onError: (error) => {
        if (showOnField(error)) setConfirming(false);
      },
    });
  }

  return (
    <form className={classes.settingsForm} noValidate onSubmit={runCheck}>
      <div className={`${classes.form} ${classes.formColumn}`}>
        <TextInput label="Name" {...form.getInputProps('name')} size="sm" />
        <TextInput label="Description" {...form.getInputProps('description')} size="sm" />
        <ActiveMqConnectionFields form={form} editing />
      </div>

      <div aria-live="polite" className={classes.form}>
        {check.isError ? <ErrorState variant="inline" error={check.error} /> : null}
        {result && checkedThis ? <ConnectionCheckPanel check={result} selfId={cluster.id} /> : null}
        {update.isError && !confirming ? <ErrorState variant="inline" error={update.error} /> : null}
      </div>

      <div className={`${classes.actions} ${classes.stickyActions}`}>
        {blocked ? (
          <Text size="xs" c="dimmed" className={classes.reason}>
            {blocked}
          </Text>
        ) : null}
        <Button type="submit" size="sm" variant="default" loading={check.isPending}>
          Check connection
        </Button>
        <Button
          size="sm"
          disabled={!passed}
          loading={update.isPending && !confirming}
          onClick={() => (credentials ? setConfirming(true) : save())}
        >
          Save connection
        </Button>
      </div>

      <ConfirmDialog
        opened={confirming}
        onClose={() => setConfirming(false)}
        title="Save the connection"
        consequence={
          <Stack gap="xs">
            <Text size="sm">
              This changes where or as whom Rahdar connects to <strong>{cluster.name}</strong>. The nodes accepted it in
              the check; if they stop accepting it later, the cluster reads as unreachable until it is corrected.
            </Text>
            {update.isError ? <ErrorState variant="inline" error={update.error} /> : null}
          </Stack>
        }
        confirmLabel="Save connection"
        tone="danger"
        pending={update.isPending}
        onConfirm={save}
      />
    </form>
  );
}
