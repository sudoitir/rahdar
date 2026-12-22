import { useEffect, useMemo, useState } from 'react';
import {
  Button,
  Collapse,
  NumberInput,
  PasswordInput,
  Select,
  Stack,
  Switch,
  TagsInput,
  Text,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';

import {
  useBridgeCredentials,
  useConfigConnectors,
  useSetBridgeCredential,
  type ConfigBridgeView,
  type ConfigDeclarationView,
} from '../api.ts';
import { ErrorState } from '../../../ui/ErrorState.tsx';
import { FieldRow } from '../../../ui/FieldRow.tsx';
import { focusFirstInvalid } from '../../../ui/formErrors.ts';
import { heldOf } from '../../../ui/held.ts';
import { notify, type ActionVerb } from '../../../ui/notify.ts';
import { keyTaken, removeItem, upsertBridge } from '../document.ts';
import { EditorDrawer } from '../EditorDrawer.tsx';
import { useReseedOnOpen } from '../useReseedOnOpen.ts';
import { useSaveDocument } from '../useSaveDocument.ts';
import { TransformerFields, type TransformerValue } from './TransformerFields.tsx';

const STORE: ActionVerb = { verb: 'Store', past: 'Stored', progressive: 'Storing' };

/** The name a bridge can carry: the broker puts it in a JMX object name. */
const MANAGEMENT_NAME = /^[^\s,=:*?"\\]*$/;

/** `ComponentConfigurationRoutingType` as a bridge accepts it; the broker's default is PASS. */
const ROUTING_TYPES = ['STRIP', 'PASS', 'ANYCAST', 'MULTICAST', 'OFFSET'];

const BOTH_ROUTES =
  'A bridge uses either static connectors or a discovery group, never both; the broker accepts only one. Remove one of them.';
const NO_ROUTE = 'A bridge needs somewhere to connect: name at least one static connector, or a discovery group.';

/** A number field as the form holds it: a number, or the text of one still being typed; empty is "not declared". */
type Count = string | number;

interface FormState {
  name: string;
  queueName: string;
  forwardingAddress: string;
  connectors: string[];
  discoveryGroupName: string;
  filter: string;
  transformer: TransformerValue;
  routingType: string;
  ha: boolean;
  useDuplicateDetection: boolean;
  concurrency: Count;
  retryInterval: Count;
  retryIntervalMultiplier: Count;
  maxRetryInterval: Count;
  initialConnectAttempts: Count;
  reconnectAttempts: Count;
  confirmationWindowSize: Count;
  producerWindowSize: Count;
  minLargeMessageSize: Count;
  checkPeriod: Count;
  connectionTtl: Count;
  clientId: string;
  credentialRef: string;
}

/** What a drag on the canvas prefills a new bridge with. */
export interface BridgePrefill {
  queueName?: string;
  forwardingAddress?: string;
}

function seedOf({ item, prefill }: { item: ConfigBridgeView | null; prefill?: BridgePrefill }): FormState {
  return {
    name: item?.name ?? '',
    queueName: item?.queueName ?? prefill?.queueName ?? '',
    forwardingAddress: item?.forwardingAddress ?? prefill?.forwardingAddress ?? '',
    connectors: item?.staticConnectors ?? [],
    discoveryGroupName: item?.discoveryGroupName ?? '',
    filter: item?.filter ?? '',
    transformer: { className: item?.transformer?.className ?? '', properties: { ...item?.transformer?.properties } },
    routingType: item?.routingType ?? '',
    ha: item?.ha ?? false,
    useDuplicateDetection: item?.useDuplicateDetection ?? false,
    concurrency: item?.concurrency ?? '',
    retryInterval: item?.retryInterval ?? '',
    retryIntervalMultiplier: item?.retryIntervalMultiplier ?? '',
    maxRetryInterval: item?.maxRetryInterval ?? '',
    initialConnectAttempts: item?.initialConnectAttempts ?? '',
    reconnectAttempts: item?.reconnectAttempts ?? '',
    confirmationWindowSize: item?.confirmationWindowSize ?? '',
    producerWindowSize: item?.producerWindowSize ?? '',
    minLargeMessageSize: item?.minLargeMessageSize ?? '',
    checkPeriod: item?.checkPeriod ?? '',
    connectionTtl: item?.connectionTtl ?? '',
    clientId: item?.clientId ?? '',
    credentialRef: item?.credentialRef ?? '',
  };
}

function blank(v: string | null | undefined): boolean {
  return !v || v.trim() === '';
}

/** Why no connector names can be offered, or null when some are known. */
function connectorsUnknownReason(
  rows: { reason?: string | null }[],
  knownCount: number,
  pending: boolean,
): string | null {
  if (rows.length === 0) {
    return pending
      ? 'Rahdar has not read the nodes’ connector names yet.'
      : 'Rahdar has no node to read connector names from.';
  }
  if (knownCount === 0) {
    return `Rahdar could not read any node's connector names: ${rows[0].reason ?? 'the read was refused'}.`;
  }
  return null;
}

/** A number field's value on the wire: empty means "not declared — keep the broker's default". */
function num(v: string | number): number | null {
  if (v === '' || v === null || v === undefined) return null;
  const n = typeof v === 'number' ? v : Number(v);
  return Number.isFinite(n) ? n : null;
}

/**
 * Edit one declared bridge (ADR-0091). Identity first — what it reads, what it
 * forwards to, and how it gets there — with the rest behind the disclosure the
 * divert editor already uses, because a bridge has over twenty fields and three
 * of them are the ones an operator came for.
 *
 * <p>Artemis has no in-place update, so a changed bridge is applied as a removal
 * and a creation. The editor says so here, in the same words the plan uses, so
 * the High hazard there is not the first time an operator reads it.
 *
 * <p>The credential is a reference into Rahdar's vault (ADR-0092). The password
 * is sealed by its own request and never enters the declaration, a revision, a
 * diff, an audit parameter or the exported XML.
 */
export function BridgeEditor({
  declaration,
  item,
  prefill,
  opened,
  onClose,
}: Readonly<{
  declaration: ConfigDeclarationView;
  item: ConfigBridgeView | null;
  prefill?: BridgePrefill;
  opened: boolean;
  onClose: () => void;
}>) {
  const [advanced, setAdvanced] = useState(false);
  const source = useMemo(() => ({ item, prefill }), [item, prefill]);
  const { save, isPending, error, reset } = useSaveDocument(declaration, onClose);
  const nodeConnectors = useConfigConnectors(declaration.clusterId, opened);
  const credentials = useBridgeCredentials(declaration.clusterId, opened);
  const storeCredential = useSetBridgeCredential(declaration.clusterId);

  const form = useForm<FormState>({
    initialValues: seedOf(source),
    validateInputOnBlur: true,
    validate: {
      name: (v) => {
        const n = v.trim();
        if (!n) return 'A bridge name is required.';
        if (keyTaken(declaration.document.bridges, (i) => i.name, n, item?.name)) {
          return `"${n}" is already declared. Edit that bridge instead.`;
        }
        return MANAGEMENT_NAME.test(n)
          ? null
          : String.raw`A bridge’s name cannot contain whitespace or any of , = : * ? " \ — the broker puts it in an object name.`;
      },
      queueName: (v) => (v.trim() ? null : 'A bridge needs the queue it reads from.'),
      forwardingAddress: (v) => (v.trim() ? null : 'A bridge needs the address it forwards to.'),
      connectors: (v, values) => {
        const discovery = !blank(values.discoveryGroupName);
        if (v.length > 0 && discovery) return BOTH_ROUTES;
        return v.length === 0 && !discovery ? NO_ROUTE : null;
      },
      discoveryGroupName: (v, values) => (values.connectors.length > 0 && !blank(v) ? BOTH_ROUTES : null),
    },
  });
  useReseedOnOpen(form, opened, source, seedOf);
  const { queueName, credentialRef } = form.values;

  // The credential store is its own request, sealed apart from the declaration, so it is its own form.
  const vault = useForm({
    initialValues: { user: '', password: '' },
    validate: { password: (v) => (v ? null : 'Storing needs the credential’s password.') },
  });

  useReseedOnOpen(vault, opened, source, () => ({ user: '', password: '' }));
  useEffect(() => {
    if (opened) setAdvanced(false);
  }, [opened, item, prefill]);

  /** Every connector name any node reported, and whether any node could be read at all. */
  const offered = useMemo(() => {
    const rows = nodeConnectors.data ?? [];
    const known = rows.filter((r) => r.known);
    const names = [...new Set(known.flatMap((r) => r.names))].sort((a, b) => a.localeCompare(b));
    return {
      names,
      /** Null while nothing is known yet — not the same as "there are none" (ADR-0049 D5). */
      unknownReason: connectorsUnknownReason(rows, known.length, nodeConnectors.isPending),
    };
  }, [nodeConnectors.data, nodeConnectors.isPending]);

  const submit = form.onSubmit(
    (v) => {
      const next: ConfigBridgeView = {
        name: v.name.trim(),
        queueName: v.queueName.trim(),
        forwardingAddress: v.forwardingAddress.trim(),
        filter: v.filter.trim() || null,
        transformer: v.transformer.className.trim()
          ? { className: v.transformer.className.trim(), properties: v.transformer.properties }
          : undefined,
        staticConnectors: v.connectors,
        discoveryGroupName: v.discoveryGroupName.trim() || null,
        ha: v.ha,
        useDuplicateDetection: v.useDuplicateDetection,
        retryInterval: num(v.retryInterval),
        retryIntervalMultiplier: num(v.retryIntervalMultiplier),
        maxRetryInterval: num(v.maxRetryInterval),
        initialConnectAttempts: num(v.initialConnectAttempts),
        reconnectAttempts: num(v.reconnectAttempts),
        confirmationWindowSize: num(v.confirmationWindowSize),
        producerWindowSize: num(v.producerWindowSize),
        minLargeMessageSize: num(v.minLargeMessageSize),
        checkPeriod: num(v.checkPeriod),
        connectionTtl: num(v.connectionTtl),
        routingType: (v.routingType || null) as ConfigBridgeView['routingType'],
        concurrency: num(v.concurrency),
        clientId: v.clientId.trim() || null,
        credentialRef: v.credentialRef.trim() || null,
      };
      save(upsertBridge(declaration.document, next, item?.name), `${item ? 'Edited' : 'Added'} bridge ${next.name}`);
    },
    (errors) => {
      // The discovery group is behind the disclosure; a refusal about the route opens it.
      if (errors.connectors || errors.discoveryGroupName) setAdvanced(true);
      focusFirstInvalid(form.getInputNode)(errors);
    },
  );

  const storeVaultCredential = vault.onSubmit(({ user, password }) =>
    storeCredential.mutate(
      { ref: credentialRef.trim(), body: { username: user.trim() || null, password } },
      {
        onSuccess: () => {
          vault.setFieldValue('password', '');
          notify.succeeded({ action: STORE, subject: `credential ${credentialRef.trim()}` });
        },
        onError: (error) => {
          if (!heldOf(error)) return;
          notify.settle(error, {
            action: STORE,
            subject: `credential ${credentialRef.trim()}`,
            cause: error.message,
            next: '',
            onHeld: () => vault.setFieldValue('password', ''),
          });
        },
      },
    ),
  );

  const remove = () => save(removeItem(declaration.document, 'bridges', item!.name), `Removed bridge ${item!.name}`);

  const credentialOptions = [
    { value: '', label: 'none — the target broker does not require a login' },
    ...(credentials.data ?? []).map((c) => ({
      value: c.ref,
      label: c.username ? `${c.ref} — as ${c.username}` : c.ref,
    })),
  ];

  return (
    <EditorDrawer
      opened={opened}
      onClose={() => {
        reset();
        onClose();
      }}
      title={item ? `Bridge ${item.name}` : 'New bridge'}
      error={error}
      submitting={isPending}
      submitLabel={`Save as revision ${declaration.revision + 1}`}
      onSubmit={submit}
      hint={Object.keys(form.errors).length > 0 ? 'Fix the fields above to continue.' : undefined}
      secondary={
        item ? (
          <Button variant="subtle" size="xs" onClick={remove} loading={isPending}>
            Remove from declaration
          </Button>
        ) : null
      }
    >
      <TextInput label="Name" {...form.getInputProps('name')} required />
      <TextInput
        label="From queue"
        description="The queue on this cluster whose messages are forwarded. It must exist on every node the bridge is applied to."
        {...form.getInputProps('queueName')}
        required
      />
      <TextInput
        label="To address"
        description="The address on the other broker. Rahdar does not read that broker from here, so it cannot check the address exists."
        {...form.getInputProps('forwardingAddress')}
        required
      />
      <TagsInput
        label="Static connectors"
        description={
          offered.unknownReason
            ? `${offered.unknownReason} Type the connector name from broker.xml; it is not checked here.`
            : 'The connector names from this cluster’s broker.xml. Type one that is not offered if the nodes disagree.'
        }
        data={offered.names}
        {...form.getInputProps('connectors')}
      />
      {item ? (
        <Text size="xs" c="dimmed">
          The broker cannot change a bridge in place, so a changed bridge is applied as a removal and a creation, in
          that order. Nothing is forwarded between the two and {queueName || 'its source queue'} accumulates. The plan
          lists it as a High hazard.
        </Text>
      ) : null}

      <div>
        <Button variant="subtle" size="xs" px={0} onClick={() => setAdvanced((a) => !a)} aria-expanded={advanced}>
          {advanced ? 'Hide advanced configuration' : 'Advanced configuration'}
        </Button>
        <Collapse expanded={advanced}>
          <Stack gap="sm" mt="sm">
            <TextInput
              label="Discovery group"
              description="Instead of static connectors, not as well as them. The broker accepts one or the other."
              {...form.getInputProps('discoveryGroupName')}
            />
            <TextInput
              label="Filter"
              description="A selector; only matching messages are forwarded. Empty forwards all."
              {...form.getInputProps('filter')}
            />
            <Select
              label="Routing type"
              description="How a forwarded message is routed on the other broker. Not declared keeps the broker's default (PASS)."
              data={[{ value: '', label: 'not declared' }, ...ROUTING_TYPES.map((v) => ({ value: v, label: v }))]}
              {...form.getInputProps('routingType')}
              allowDeselect={false}
            />
            <TransformerFields
              value={form.values.transformer}
              onChange={(next) => form.setFieldValue('transformer', next)}
              what="forwarded"
            />

            <Select
              label="Credential"
              description="Held in Rahdar's vault. The declaration carries only this reference — never a password, here, in a revision, in a difference between revisions, in an audit record or in exported XML."
              data={credentialOptions}
              {...form.getInputProps('credentialRef')}
              allowDeselect={false}
            />
            <FieldRow>
              <TextInput
                label="Store a credential as"
                description="A name for it. Storing does not save the declaration; choose it above afterwards."
                size="xs"
                {...form.getInputProps('credentialRef')}
              />
              <TextInput label="User" size="xs" {...vault.getInputProps('user')} />
              <PasswordInput label="Password" size="xs" {...vault.getInputProps('password')} />
              <Button
                variant="default"
                size="xs"
                loading={storeCredential.isPending}
                disabled={!credentialRef.trim()}
                onClick={() => storeVaultCredential()}
              >
                Store credential
              </Button>
            </FieldRow>
            {credentialRef.trim() ? null : (
              <Text size="sm" c="dimmed">
                Storing needs a name for the credential and its password.
              </Text>
            )}
            {storeCredential.isError && !heldOf(storeCredential.error) ? (
              <ErrorState variant="inline" error={storeCredential.error} />
            ) : null}

            <Switch
              label="Highly available"
              description="Reconnect to the target's backup when the primary fails over."
              {...form.getInputProps('ha', { type: 'checkbox' })}
            />
            <Switch
              label="Use duplicate detection"
              description="Adds a duplicate id so the target broker drops a message the bridge sends twice after a reconnect."
              {...form.getInputProps('useDuplicateDetection', { type: 'checkbox' })}
            />
            <FieldRow>
              <NumberInput
                label="Concurrency"
                description="Workers. Above one, the broker deploys the bridge once per worker."
                min={1}
                {...form.getInputProps('concurrency')}
              />
              <NumberInput label="Retry interval (ms)" min={1} {...form.getInputProps('retryInterval')} />
              <NumberInput
                label="Retry interval multiplier"
                min={0}
                step={0.1}
                {...form.getInputProps('retryIntervalMultiplier')}
              />
            </FieldRow>
            <FieldRow>
              <NumberInput label="Max retry interval (ms)" min={1} {...form.getInputProps('maxRetryInterval')} />
              <NumberInput
                label="Initial connect attempts"
                description="-1 retries forever."
                min={-1}
                {...form.getInputProps('initialConnectAttempts')}
              />
              <NumberInput
                label="Reconnect attempts"
                description="-1 retries forever."
                min={-1}
                {...form.getInputProps('reconnectAttempts')}
              />
            </FieldRow>
            <FieldRow>
              <NumberInput
                label="Confirmation window size (bytes)"
                description="-1 disables it."
                min={-1}
                {...form.getInputProps('confirmationWindowSize')}
              />
              <NumberInput
                label="Producer window size (bytes)"
                description="-1 is unlimited."
                min={-1}
                {...form.getInputProps('producerWindowSize')}
              />
              <NumberInput
                label="Min large message size (bytes)"
                min={1}
                {...form.getInputProps('minLargeMessageSize')}
              />
            </FieldRow>
            <FieldRow>
              <NumberInput label="Check period (ms)" min={1} {...form.getInputProps('checkPeriod')} />
              <NumberInput
                label="Connection TTL (ms)"
                description="-1 never times out."
                min={-1}
                {...form.getInputProps('connectionTtl')}
              />
              <TextInput label="Client id" {...form.getInputProps('clientId')} />
            </FieldRow>
            <Text size="xs" c="dimmed">
              The broker reports back only thirteen of a bridge’s fields, so an apply verifies those and says nothing
              about the rest. The window sizes, the large-message size, the check period, the connection TTL, the
              routing type, the concurrency, the client id, the initial connect attempts and the credential are not
              among them (ADR-0091).
            </Text>
          </Stack>
        </Collapse>
      </div>
    </EditorDrawer>
  );
}
