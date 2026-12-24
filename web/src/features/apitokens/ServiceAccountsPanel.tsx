import { useState } from 'react';
import { Button, Drawer, Modal, Stack, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { ApiError } from '../../kernel/api/request.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { DialogActions, useDiscardGuard } from '../../ui/DialogActions.tsx';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { Section } from '../../ui/Section.tsx';
import { DataTable, type Column } from '../../ui/table/index.ts';
import {
  GrantModal,
  grantText,
  RemoveGrantDialog,
  UserEnabled,
  UserGrants,
  useScopeLabel,
  useServiceAccounts,
  useSetUserDisabled,
  withNotice,
  type AccountRow,
  type ServiceAccountView,
} from '../security/index.ts';
import { ApiKeysPanel } from './ApiKeysPanel.tsx';
import { useCreateServiceAccount, type KeyOwner } from './api.ts';

const CREATE: ActionVerb = { verb: 'Create', past: 'Created', progressive: 'Creating' };
const ENABLE: ActionVerb = { verb: 'Enable', past: 'Enabled', progressive: 'Enabling' };
const DISABLE: ActionVerb = { verb: 'Disable', past: 'Disabled', progressive: 'Disabling' };

const rowKey = (a: ServiceAccountView) => a.id;
const asRow = (a: ServiceAccountView): AccountRow => ({ ...a, username: a.name });

/** Accounts for pipelines and scripts, with their roles and keys. Requires `user:admin`. */
export function ServiceAccountsPanel() {
  const accounts = useServiceAccounts();
  const setDisabled = useSetUserDisabled();
  const scopeLabel = useScopeLabel();
  const [createOpen, setCreateOpen] = useState(false);
  const [keysOf, setKeysOf] = useState<KeyOwner | null>(null);
  const [grantingFor, setGrantingFor] = useState<AccountRow | null>(null);
  // The dialogs keep what they were about while they fade out, so their words do not change under the reader.
  const [removing, setRemoving] = useState<{ user: AccountRow; grant: AccountRow['grants'][number] } | null>(null);
  const [removeOpen, setRemoveOpen] = useState(false);
  const [disabling, setDisabling] = useState<AccountRow | null>(null);
  const [disableOpen, setDisableOpen] = useState(false);

  const change = (a: AccountRow, onDone?: () => void) =>
    setDisabled.mutate(
      { userId: a.id, disabled: !a.disabled },
      withNotice(
        a.disabled ? ENABLE : DISABLE,
        a.username,
        `The account is still ${a.disabled ? 'disabled' : 'enabled'}. Try again.`,
        onDone,
      ),
    );

  const controls = {
    scopeLabel,
    togglingId: setDisabled.isPending ? setDisabled.variables?.userId : undefined,
    onGrant: setGrantingFor,
    onRemoveGrant: (user: AccountRow, grant: AccountRow['grants'][number]) => {
      setRemoving({ user, grant });
      setRemoveOpen(true);
    },
    onToggle: (a: AccountRow) => {
      if (a.disabled) {
        change(a);
        return;
      }
      setDisabling(a);
      setDisableOpen(true);
    },
  };

  // Built each render: the cells carry what is busy right now.
  const columns: Column<ServiceAccountView>[] = [
    { id: 'name', header: 'Name', accessor: (a) => a.name, kind: 'identifier', priority: 'essential' },
    {
      id: 'grants',
      header: 'Roles',
      accessor: (a) => a.grants.map((g) => grantText(g, scopeLabel)).join(', ') || 'none',
      cell: (a) => <UserGrants user={asRow(a)} controls={controls} />,
      kind: 'text',
      wrap: true,
      priority: 'high',
    },
    {
      id: 'createdBy',
      header: 'Created by',
      accessor: (a) => a.createdBy ?? 'Unknown',
      kind: 'text',
      priority: 'low',
    },
    {
      id: 'enabled',
      header: 'Enabled',
      accessor: (a) => (a.disabled ? 'disabled' : 'enabled'),
      cell: (a) => <UserEnabled user={asRow(a)} controls={controls} />,
      kind: 'status',
      priority: 'essential',
    },
    {
      id: 'actions',
      header: 'Actions',
      accessor: () => 'API keys',
      cell: (a) => (
        <Button variant="default" size="compact-sm" aria-label={`API keys of ${a.name}`} onClick={() => setKeysOf(a)}>
          API keys
        </Button>
      ),
      kind: 'status',
      min: 8,
      priority: 'essential',
    },
  ];

  return (
    <Section title="Service accounts" description="For pipelines and scripts. Nobody can sign in to one.">
      <DataTable
        variant="static"
        label="Service accounts"
        storageKey="apitokens.service-accounts"
        columns={columns}
        data={accounts.data ?? []}
        rowKey={rowKey}
        loading={accounts.isPending}
        error={
          accounts.isError ? <ErrorState error={accounts.error} onRetry={() => void accounts.refetch()} /> : undefined
        }
        toolbar={{ primary: <Button onClick={() => setCreateOpen(true)}>New service account</Button> }}
        empty={
          <EmptyState
            kind="empty"
            title="No service accounts"
            description="Create one for a pipeline, so its keys keep working when a person leaves."
          />
        }
      />

      <NewAccountModal opened={createOpen} onClose={() => setCreateOpen(false)} />
      <GrantModal user={grantingFor} onClose={() => setGrantingFor(null)} />
      <RemoveGrantDialog
        removing={removing}
        scopeLabel={scopeLabel}
        opened={removeOpen}
        onClose={() => setRemoveOpen(false)}
      />
      <ConfirmDialog
        opened={disableOpen}
        onClose={() => setDisableOpen(false)}
        title={disabling ? `Disable ${disabling.username}?` : 'Disable account?'}
        tone="danger"
        pending={setDisabled.isPending}
        confirmLabel="Disable account"
        consequence={
          disabling
            ? `Everything that uses a key of ${disabling.username} is refused from its next request on. Enabling the account again restores its keys.`
            : ''
        }
        onConfirm={() => disabling && change(disabling, () => setDisableOpen(false))}
      />
      <Drawer
        opened={keysOf !== null}
        onClose={() => setKeysOf(null)}
        position="right"
        size="xl"
        title={keysOf ? `API keys of ${keysOf.name}` : ''}
      >
        {keysOf ? <ApiKeysPanel account={keysOf} /> : null}
      </Drawer>
    </Section>
  );
}

function NewAccountModal({ opened, onClose }: Readonly<{ opened: boolean; onClose: () => void }>) {
  const create = useCreateServiceAccount();
  const form = useForm({
    initialValues: { name: '' },
    validateInputOnBlur: true,
    validate: { name: (v) => (v.trim() ? null : 'Name it after what will use it.') },
  });
  const close = () => {
    onClose();
    create.reset();
    form.reset();
  };
  const guard = useDiscardGuard(form.isDirty(), close);

  const submit = form.onSubmit(({ name }) => {
    const subject = `service account ${name.trim()}`;
    create.mutate(name.trim(), {
      onSuccess: () => {
        notify.succeeded({ action: CREATE, subject });
        close();
      },
      onError: (error) => {
        // A name that is taken is explained beside its field.
        if (error instanceof ApiError && error.type.endsWith('/duplicate-username')) {
          form.setErrors({ name: error.message });
          form.getInputNode('name')?.focus();
          return;
        }
        notify.settle(error, {
          action: CREATE,
          subject,
          cause: error.message,
          next: 'No account was created. Try again.',
          onHeld: close,
        });
      },
    });
  }, focusFirstInvalid(form.getInputNode));

  return (
    <Modal opened={opened} {...guard.modalProps} title="New service account">
      <form noValidate onSubmit={submit}>
        <Stack gap="sm">
          {guard.prompt}
          <TextInput
            label="Name"
            description="Shown in the audit trail for everything it does."
            {...form.getInputProps('name')}
            required
          />
          <DialogActions>
            <Button variant="default" onClick={guard.modalProps.onClose}>
              Cancel
            </Button>
            <Button type="submit" loading={create.isPending}>
              Create service account
            </Button>
          </DialogActions>
        </Stack>
      </form>
    </Modal>
  );
}
