import { useEffect, useState } from 'react';
import { Button, Group, Input, PasswordInput, Select, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { SECRET_KEY, useConnectPlugins, type ConnectorDetail, type ConnectorOp } from './connectApi.ts';

/** One setting of the form. A masked one starts empty: leaving it so keeps the stored secret. */
interface Row {
  /** Identifies the row across edits of its name, so typing a name does not rebuild the row. */
  id: string;
  key: string;
  value: string;
  /** The key is one the connector already has, so its name cannot change. */
  existing: boolean;
  masked: boolean;
  /** The operator took it out of the connector. */
  removed: boolean;
  /** What the connector had, to tell a change from no change. */
  original: string | null;
  /** What may be read of a value that has a secret inside. */
  shown?: string | null;
}

interface Values {
  name: string;
  plugin: string;
  rows: Row[];
}

const FIXED = ['name'];
let rowCount = 0;
const rowId = (): string => `row-${(rowCount += 1)}`;
const CLASS_KEY = 'connector.class';

function initial(connector: ConnectorDetail | null): Values {
  if (!connector) return { name: '', plugin: '', rows: [] };
  return {
    name: connector.name,
    plugin: connector.plugin,
    rows: connector.config
      .filter((s) => !FIXED.includes(s.key) && s.key !== CLASS_KEY)
      .map((s) => ({
        id: rowId(),
        key: s.key,
        value: s.masked ? '' : (s.value ?? ''),
        existing: true,
        masked: s.masked,
        removed: false,
        original: s.masked ? null : (s.value ?? ''),
        shown: s.masked ? s.value : null,
      })),
  };
}

function keptWords(row: Row): string | undefined {
  if (row.shown) return `Unchanged until you enter the whole value. Now: ${row.shown}`;
  return row.masked ? 'A secret: unchanged until you enter a new one.' : undefined;
}

const isSecret = (r: Row): boolean => r.masked || SECRET_KEY.test(r.key);

/** The operation the values describe, or null when nothing would change. */
function opOf(values: Values, connector: ConnectorDetail | null): ConnectorOp | null {
  const live = values.rows.filter((r) => !r.removed && r.key.trim());
  if (!connector) {
    const config: Record<string, string> = { [CLASS_KEY]: values.plugin };
    for (const r of live) config[r.key.trim()] = r.value;
    return { kind: 'create', name: values.name.trim(), config };
  }
  const set: Record<string, string> = {};
  for (const r of live) {
    const changed = r.masked ? r.value !== '' : r.value !== r.original;
    if (changed || !r.existing) set[r.key.trim()] = r.value;
  }
  const remove = values.rows.filter((r) => r.removed && r.existing).map((r) => r.key);
  if (Object.keys(set).length === 0 && remove.length === 0) return null;
  return { kind: 'config', name: connector.name, set, remove };
}

/**
 * The form that creates a connector or edits its settings. A secret is a password input that never shows the stored
 * value: a stored one starts empty and reads "unchanged" until a new one is typed. Nothing is sent from here; the values
 * go to the review, which says what would change.
 */
export function ConnectConfigDialog({
  clusterId,
  connector,
  opened,
  onClose,
  onReview,
}: Readonly<{
  clusterId: string;
  /** The connector being edited; null to create one. */
  connector: ConnectorDetail | null;
  opened: boolean;
  onClose: () => void;
  onReview: (op: ConnectorOp) => void;
}>) {
  const creating = connector === null;
  // A review was asked for with nothing to review.
  const [untouched, setUntouched] = useState(false);
  const plugins = useConnectPlugins(clusterId, opened && creating);
  const form = useForm<Values>({
    initialValues: initial(connector),
    validateInputOnBlur: true,
    validate: {
      name: (v) => (!creating || v.trim() ? null : 'Enter a name for the connector.'),
      plugin: (v) => (!creating || v ? null : 'Choose the connector class.'),
      rows: {
        key: (v, all, path) => {
          const index = Number(path.split('.')[1]);
          const row = all.rows[index];
          if (row.removed) return null;
          if (!v.trim()) return row.value ? 'Enter the setting name, or remove this row.' : 'Enter the setting name.';
          const dup = all.rows.some((other, i) => i !== index && !other.removed && other.key.trim() === v.trim());
          return dup ? `${v.trim()} is set twice.` : null;
        },
      },
    },
  });
  useEffect(() => {
    if (opened) {
      form.setValues(initial(connector));
      form.resetDirty();
      form.clearErrors();
      setUntouched(false);
    }
    // The form is rebuilt only when the dialog opens for another connector.
    // oxlint-disable-next-line react-hooks/exhaustive-deps
  }, [opened, connector]);

  const submit = form.onSubmit((values) => {
    const op = opOf(values, connector);
    if (!op) {
      setUntouched(true);
      return;
    }
    onReview(op);
  }, focusFirstInvalid(form.getInputNode));

  return (
    <ConfirmDialog
      scroll="dialog"
      opened={opened}
      onClose={onClose}
      title={creating ? 'New connector' : `Edit the settings of ${connector.name}`}
      confirmLabel="Review change"
      size="lg"
      onConfirm={() => submit()}
      consequence={
        <Stack gap="sm">
          <Text size="sm">Nothing is changed yet: you review what the change does before it is applied.</Text>
          {creating ? (
            <>
              <TextInput label="Name" autoComplete="off" data-autofocus {...form.getInputProps('name')} />
              {plugins.isPending ? <LoadingState label="Reading the connector classes" /> : null}
              {plugins.isError ? <ErrorState variant="inline" error={plugins.error} /> : null}
              {plugins.data ? (
                <Select
                  label="Connector class"
                  searchable
                  allowDeselect={false}
                  data={plugins.data.data.map((p) => ({
                    value: p.class,
                    label: `${p.class} (${p.type.toLowerCase()}${p.version ? ` ${p.version}` : ''})`,
                  }))}
                  {...form.getInputProps('plugin')}
                />
              ) : null}
            </>
          ) : (
            <Text size="sm">Class {connector.plugin}.</Text>
          )}
          {form.values.rows.map((row, i) =>
            row.removed ? (
              <Group key={row.id} justify="space-between">
                <Text size="sm">{row.key} will be removed.</Text>
                <Button
                  size="compact-xs"
                  variant="subtle"
                  onClick={() => form.setFieldValue(`rows.${i}.removed`, false)}
                >
                  Keep {row.key}
                </Button>
              </Group>
            ) : (
              <Group key={row.id} align="flex-start" wrap="nowrap">
                {row.existing ? (
                  // A setting the connector has keeps its name: it is a fact about it, not a field to edit.
                  <Stack gap={0} style={{ flex: 1 }}>
                    <Text size="sm" fw="strong">
                      Setting
                    </Text>
                    <Text size="sm" ff="monospace" mt="xs">
                      {row.key}
                    </Text>
                  </Stack>
                ) : (
                  <TextInput
                    label="Setting"
                    autoComplete="off"
                    spellCheck={false}
                    style={{ flex: 1 }}
                    {...form.getInputProps(`rows.${i}.key`)}
                  />
                )}
                {isSecret(row) ? (
                  <PasswordInput
                    label={`Value of ${row.key || 'the setting'}`}
                    description={keptWords(row)}
                    inputWrapperOrder={['label', 'input', 'description', 'error']}
                    autoComplete="new-password"
                    style={{ flex: 1, minInlineSize: 0 }}
                    styles={{ description: { overflowWrap: 'anywhere' } }}
                    {...form.getInputProps(`rows.${i}.value`)}
                  />
                ) : (
                  <TextInput
                    label={`Value of ${row.key || 'the setting'}`}
                    autoComplete="off"
                    spellCheck={false}
                    style={{ flex: 1 }}
                    {...form.getInputProps(`rows.${i}.value`)}
                  />
                )}
                <Button
                  size="compact-xs"
                  variant="subtle"
                  mt="xl"
                  aria-label={`Remove ${row.key || 'this setting'}`}
                  onClick={() =>
                    row.existing ? form.setFieldValue(`rows.${i}.removed`, true) : form.removeListItem('rows', i)
                  }
                >
                  Remove
                </Button>
              </Group>
            ),
          )}
          <Button
            size="xs"
            variant="default"
            style={{ alignSelf: 'flex-start' }}
            onClick={() =>
              form.insertListItem('rows', {
                id: rowId(),
                key: '',
                value: '',
                existing: false,
                masked: false,
                removed: false,
                original: null,
              })
            }
          >
            Add a setting
          </Button>
          {untouched && opOf(form.values, connector) === null ? (
            <Input.Error role="alert">Nothing has changed yet. Edit a setting, or close this.</Input.Error>
          ) : null}
        </Stack>
      }
    />
  );
}
