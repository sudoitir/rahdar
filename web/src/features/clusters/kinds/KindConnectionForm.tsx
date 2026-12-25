import { useState } from 'react';
import { Button, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';
import type { UseMutationResult } from '@tanstack/react-query';

import { ApiError } from '../../../kernel/api/request.ts';
import { useUnsavedSection } from '../../../kernel/shell/SectionNav.tsx';
import { ErrorState } from '../../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../../ui/formErrors.ts';
import { PermissionGate } from '../../../ui/PermissionGate.tsx';
import type { GateVerdict } from '../../../ui/permissionGate.ts';
import { ClusterIdentityFields } from '../ClusterIdentityFields.tsx';
import classes from '../Clusters.module.css';
import type { PluginClusterCheck, PluginClusterDetail, PluginClusterKind } from './api.ts';
import { KindCheck } from './KindCheck.tsx';
import { KindFields } from './KindFields.tsx';
import {
  connectionOf,
  pathOf,
  problemsOf,
  type KindConnection,
  type KindValues,
  type StoredSecrets,
} from './kindForm.ts';

/** What the server says of single fields: each mistake in what was entered, or the one address it does not allow. */
function refusals(error: unknown): { field: string; message: string }[] {
  if (!(error instanceof ApiError)) return [];
  if (error.fieldErrors.length > 0) return error.fieldErrors;
  const { field } = error.problem;
  return typeof field === 'string' ? [{ field, message: error.message }] : [];
}

/**
 * The form of a cluster whose kind a plugin adds, to register one and to change one. As with a broker, saving waits for a
 * passing check of exactly these values; a change of the name alone has nothing to check.
 */
export function KindConnectionForm<B>({
  kind,
  initial,
  stored,
  editing = false,
  bodyOf,
  check,
  save,
  saveLabel,
  gate,
  onSaved,
}: Readonly<{
  kind: PluginClusterKind;
  initial: KindValues;
  stored: StoredSecrets;
  editing?: boolean;
  /** The request. `connection` is left out when it is as it was. */
  bodyOf: (values: KindValues, connection: KindConnection | undefined) => B;
  check: UseMutationResult<PluginClusterCheck, ApiError, B>;
  save: UseMutationResult<PluginClusterDetail, ApiError, B>;
  saveLabel: string;
  gate: { what: string; verdict: GateVerdict };
  onSaved: (detail: PluginClusterDetail) => void;
}>) {
  const [checkedFor, setCheckedFor] = useState<string | null>(null);
  // An error that is shown on its fields is not said again below them.
  const [onFields, setOnFields] = useState<unknown>(null);
  const [first] = useState(() => JSON.stringify(connectionOf(kind, initial, stored)));
  const form = useForm<KindValues>({
    initialValues: initial,
    validateInputOnBlur: true,
    validate: (values) => problemsOf(kind, values, stored),
  });

  useUnsavedSection(editing && form.isDirty());

  const connection = connectionOf(kind, form.values, stored);
  const signature = JSON.stringify(connection);
  const unchanged = editing && signature === first && !stored.lost;
  const checkedThis = checkedFor === signature;
  const result = checkedThis ? check.data : undefined;
  const passed = unchanged || result?.passed === true;
  const blocked = gate.verdict.kind === 'blocked';

  function showOnFields(error: unknown) {
    const all = refusals(error).map(({ field, message }) => [pathOf(kind, form.values, field), message] as const);
    if (all.length === 0 || all.some(([path]) => path === null)) return;
    const errors = Object.fromEntries(all as [string, string][]);
    form.setErrors(errors);
    setOnFields(error);
    focusFirstInvalid(form.getInputNode)(errors);
  }

  const runCheck = form.onSubmit((values) => {
    setCheckedFor(signature);
    setOnFields(null);
    save.reset();
    check.mutate(bodyOf(values, connection), { onError: showOnFields });
  }, focusFirstInvalid(form.getInputNode));

  const runSave = () => {
    setOnFields(null);
    form.onSubmit(
      (values) =>
        save.mutate(bodyOf(values, unchanged ? undefined : connection), { onSuccess: onSaved, onError: showOnFields }),
      focusFirstInvalid(form.getInputNode),
    )();
  };

  function reason(): string | null {
    if (blocked || passed) return null;
    if (check.isPending) return 'Checking the connection…';
    if (result) return 'The check did not pass. Fix what it reports, then check again.';
    if (check.data && !checkedThis) return 'Check the connection again: the details changed since the last check.';
    return 'Check the connection first.';
  }
  const why = reason();

  return (
    <form className={classes.form} noValidate onSubmit={runCheck}>
      {editing ? (
        <>
          <TextInput label="Name" required {...form.getInputProps('name')} />
          <TextInput label="Description" {...form.getInputProps('description')} />
        </>
      ) : (
        <ClusterIdentityFields input={(path) => form.getInputProps(path)} nameHint="Shown in every list." />
      )}
      <KindFields kind={kind} form={form} stored={stored} />

      <div aria-live="polite" className={classes.form}>
        {checkedThis && check.isError && check.error !== onFields ? (
          <ErrorState variant="inline" error={check.error} />
        ) : null}
        {result ? <KindCheck check={result} /> : null}
        {save.isError && save.error !== onFields ? <ErrorState variant="inline" error={save.error} /> : null}
      </div>

      <div className={`${classes.actions} ${classes.stickyActions}`}>
        {why ? (
          <Text size="xs" c="dimmed" className={classes.reason}>
            {why}
          </Text>
        ) : null}
        <Button type="submit" variant="default" loading={check.isPending}>
          Check connection
        </Button>
        <PermissionGate what={gate.what} verdict={gate.verdict}>
          <Button loading={save.isPending} disabled={blocked || !passed} onClick={runSave}>
            {saveLabel}
          </Button>
        </PermissionGate>
      </div>
    </form>
  );
}
