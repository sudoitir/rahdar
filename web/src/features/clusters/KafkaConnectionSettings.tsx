import { useState } from 'react';
import { Box, Button, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { useCan } from '../../kernel/auth/useCan.ts';
import { useUnsavedSection } from '../../kernel/shell/SectionNav.tsx';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { DescriptionList, type DescriptionItem } from '../../ui/DescriptionList.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { permissionGate } from '../../ui/permissionGate.ts';
import {
  useCheckConnectionEdit,
  useUpdateConnection,
  type ClusterDetail,
  type KafkaConnection,
  type UpdateClusterRequest,
} from './api.ts';
import classes from './Clusters.module.css';
import { kafkaConnection, kafkaFieldsOf, kafkaProblems, secretRequired, type KafkaFields } from './kafkaConnection.ts';
import { checkPassed } from './connectionCheck.ts';
import { ConnectionCheckPanel } from './ConnectionCheckPanel.tsx';
import { KafkaConnectionFields } from './KafkaConnectionFields.tsx';

const SAVE: ActionVerb = { verb: 'Save', past: 'Saved', progressive: 'Saving' };

interface Fields extends KafkaFields {
  name: string;
  description: string;
}

const yesNo = (v: boolean): string => (v ? 'Stored' : 'None');

/** What a stored Kafka connection says, in words; a secret is only ever "Stored". */
function connectionFacts(cluster: ClusterDetail, stored: KafkaConnection): DescriptionItem[] {
  const f = kafkaFieldsOf(
    stored,
    cluster.connection?.kafka?.registrySecretStored ?? false,
    cluster.connection?.kafka?.connectSecretStored ?? false,
  );
  const items: DescriptionItem[] = [
    { term: 'Name', value: cluster.name },
    { term: 'Description', value: cluster.description || 'None' },
    { term: 'Bootstrap servers', value: f.bootstrap.replaceAll('\n', ', ') },
    { term: 'Security protocol', value: f.securityProtocol },
  ];
  if (f.saslMechanism) items.push({ term: 'SASL mechanism', value: f.saslMechanism });
  if (f.username) items.push({ term: 'User', value: f.username });
  if (f.oauthTokenUrl) {
    items.push({ term: 'Token endpoint', value: f.oauthTokenUrl }, { term: 'OAuth client id', value: f.oauthClientId });
    if (f.oauthScope) items.push({ term: 'Scope', value: f.oauthScope });
    if (f.oauthExtensions) items.push({ term: 'Extensions', value: f.oauthExtensions.replaceAll('\n', ', ') });
  }
  items.push({ term: 'Certificate', value: f.tlsBundle || 'The system default' });
  if (f.clientId) items.push({ term: 'Client id', value: f.clientId });
  items.push({ term: 'Schema registry', value: f.registryKind === 'confluent' ? f.registryUrl : 'None' });
  if (f.registryKind === 'confluent') items.push({ term: 'Registry credential', value: yesNo(f.registrySecretStored) });
  items.push({ term: 'Kafka Connect', value: f.connectUrl || 'None' });
  if (f.connectUrl) items.push({ term: 'Connect credential', value: yesNo(f.connectSecretStored) });
  return items;
}

/**
 * The connection of a registered Kafka cluster, edited with the fields registration uses. A change is
 * checked first, broker by broker, with nothing saved; saving is offered once the check of exactly these
 * values passed. A secret left empty keeps the stored one, except where the connection now goes somewhere
 * new or as someone else: then it is asked for again, because a stored secret is never sent there.
 */
export function KafkaConnectionForm({
  cluster,
  stored,
}: Readonly<{ cluster: ClusterDetail; stored: KafkaConnection }>) {
  const { can, loading } = useCan();
  // Changing a connection needs the right to; a reader sees the settings and cannot edit them.
  const gate = permissionGate(can('cluster:write', cluster.id), 'Change the connection', { loading });
  const readOnly = gate.kind === 'blocked';
  const check = useCheckConnectionEdit(cluster.id);
  const update = useUpdateConnection(cluster.id);
  const [checkedFor, setCheckedFor] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);

  const form = useForm<Fields>({
    initialValues: {
      ...kafkaFieldsOf(
        stored,
        cluster.connection?.kafka?.registrySecretStored ?? false,
        cluster.connection?.kafka?.connectSecretStored ?? false,
      ),
      name: cluster.name,
      description: cluster.description ?? '',
    },
    validateInputOnBlur: true,
    validate: (values) => ({
      ...kafkaProblems(values, stored),
      ...(values.name.trim() ? {} : { name: 'Enter a name.' }),
    }),
  });
  useUnsavedSection(form.isDirty());
  const f = form.values;

  const request: UpdateClusterRequest = {
    name: f.name.trim(),
    description: f.description,
    connection: kafkaConnection(f),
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
  const credentials =
    secretRequired(f, stored) ||
    f.password !== '' ||
    f.token !== '' ||
    f.oauthClientSecret !== '' ||
    f.registryCredentials !== '' ||
    f.connectCredentials !== '';

  function reason(): string | null {
    if (gate.kind === 'blocked') return gate.reason;
    if (passed) return null;
    if (check.isPending) return 'Checking the connection…';
    if (result && checkedThis) return 'The check did not pass. Fix what it reports above, then check again.';
    if (result) return 'Check again: the values changed since the last check.';
    return 'Check the connection before saving.';
  }
  const blocked = reason();

  const runCheck = form.onSubmit(() => {
    update.reset();
    setCheckedFor(signature);
    check.mutate(request);
  }, focusFirstInvalid(form.getInputNode));

  function save() {
    update.mutate(request, {
      onSuccess: () => {
        notify.succeeded({ action: SAVE, subject: `the connection of ${cluster.name}` });
        form.setFieldValue('password', '');
        form.setFieldValue('token', '');
        form.setFieldValue('oauthClientSecret', '');
        form.setFieldValue('registryCredentials', '');
        form.setFieldValue('connectCredentials', '');
        form.resetDirty();
        check.reset();
        setCheckedFor(null);
        setConfirming(false);
      },
    });
  }

  // A reader is shown the connection as facts, not as disabled inputs: nothing in it is a control that cannot be used.
  if (readOnly) {
    return (
      <div className={classes.settingsForm}>
        <DescriptionList label="Connection" items={connectionFacts(cluster, stored)} />
        <Text size="xs" c="dimmed" className={classes.reason}>
          {gate.reason}
        </Text>
      </div>
    );
  }

  return (
    <form className={`${classes.settingsForm} ${classes.formColumn}`} noValidate onSubmit={runCheck}>
      <Box component="fieldset" disabled={readOnly} bd={0} p={0} m={0} miw={0}>
        <div className={classes.formGroup}>
          <TextInput label="Name" {...form.getInputProps('name')} size="sm" />
          <TextInput label="Description" {...form.getInputProps('description')} size="sm" />
          <KafkaConnectionFields form={form} editing />
        </div>
      </Box>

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
        <Button type="submit" size="sm" variant="default" disabled={readOnly} loading={check.isPending}>
          Check connection
        </Button>
        <Button
          size="sm"
          disabled={!passed || readOnly}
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
              This changes where or as whom Rahdar connects to <strong>{cluster.name}</strong>. The brokers accepted it
              in the check; if they stop accepting it later, the cluster reads as unreachable until it is corrected.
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
