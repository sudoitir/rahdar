import { useEffect } from 'react';
import { Checkbox, Group, Select, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { BYTE_UNITS, capital, entityWords, inUnit, isByteRate, limitWords, toBytes, unitFor } from './quotaWords.ts';
import { QUOTA_KEYS, type Quota, type QuotaChange, type QuotaPart } from './quotasApi.ts';
import type { ApiError } from '../../kernel/api/request.ts';

type Shape = 'user' | 'client-id' | 'user-client-id' | 'ip';

const SHAPES: { value: Shape; label: string }[] = [
  { value: 'user', label: 'A user' },
  { value: 'client-id', label: 'A client id' },
  { value: 'user-client-id', label: 'A user and a client id' },
  { value: 'ip', label: 'An address' },
];

interface Values {
  /** The entity is the existing quota's and cannot change here. */
  fixed: boolean;
  shape: Shape;
  userName: string;
  userDefault: boolean;
  clientName: string;
  clientDefault: boolean;
  /** The amount typed for each limit, in the unit chosen for it. */
  limits: Record<string, string>;
  /** The unit of each byte rate; the other limits have their one unit in their label. */
  units: Record<string, string>;
}

const blankLimits = (): Record<string, string> => Object.fromEntries(QUOTA_KEYS.map((k) => [k.key, '']));

function initial(quota: Quota | null): Values {
  const limits = blankLimits();
  const units: Record<string, string> = Object.fromEntries(QUOTA_KEYS.map((k) => [k.key, 'MiB/s']));
  for (const [key, value] of Object.entries(quota?.limits ?? {})) {
    if (isByteRate(key)) {
      units[key] = unitFor(value);
      limits[key] = inUnit(value, units[key]);
    } else limits[key] = String(value);
  }
  return {
    fixed: quota !== null,
    shape: 'user',
    userName: '',
    userDefault: false,
    clientName: '',
    clientDefault: false,
    limits,
    units,
  };
}

/** The entity the form describes, in the wire form the server reads. */
function entityOf(v: Values): QuotaPart[] {
  const user: QuotaPart = { type: 'user', name: v.userDefault ? null : v.userName.trim() };
  const client: QuotaPart = { type: 'client-id', name: v.clientDefault ? null : v.clientName.trim() };
  if (v.shape === 'user') return [user];
  if (v.shape === 'client-id') return [client];
  if (v.shape === 'user-client-id') return [user, client];
  return [{ ...user, type: 'ip' }];
}

/** What a limit field says under it: what it is now. */
function limitHint(k: (typeof QUOTA_KEYS)[number], quota: Quota | null): string {
  const now = quota && k.key in quota.limits ? `Now ${limitWords(k.key, quota.limits[k.key])}. ` : '';
  return `${now}In ${isByteRate(k.key) ? 'the unit chosen beside it' : k.unit}.`;
}

const NUMBER = /^\d+(\.\d+)?$/;

/** The change the limits describe against the quota they started from: a value sets, an emptied one removes. */
function changeOf(values: Values, quota: Quota | null): QuotaChange {
  const set: Record<string, number> = {};
  const remove: string[] = [];
  for (const [key, text] of Object.entries(values.limits)) {
    const t = text.trim();
    const had = quota?.limits[key];
    if (t) {
      const amount = isByteRate(key) ? toBytes(Number(t), values.units[key] ?? 'B/s') : Number(t);
      // Only a limit that differs is a change; an untouched one would make the review and the audit show a no-op.
      if (had === undefined || amount !== had) set[key] = amount;
    } else if (had !== undefined) remove.push(key);
  }
  return { entity: quota?.entity ?? entityOf(values), set, remove };
}

/** Server messages by limit, for the field they name. */
function serverErrors(error: ApiError | null): Record<string, string> {
  const out: Record<string, string> = {};
  for (const e of error?.fieldErrors ?? []) {
    const key = e.field.replace(/^(set|limits)\./, '');
    if (QUOTA_KEYS.some((k) => k.key === key)) out[`limits.${key}`] = e.message;
  }
  return out;
}

/**
 * The form for one quota: for a new quota the entity it applies to, for an existing one the entity as a fact, and in
 * both the limits. An emptied limit that was set is removed. Nothing is sent from here: the values go to the review.
 */
export function QuotaEditDialog({
  quota,
  opened,
  pending,
  error,
  onClose,
  onReview,
}: Readonly<{
  /** The quota being changed; null for a new one. */
  quota: Quota | null;
  opened: boolean;
  pending: boolean;
  /** The refusal of the last review, shown beside the fields it names. */
  error: ApiError | null;
  onClose: () => void;
  onReview: (change: QuotaChange) => void;
}>) {
  const form = useForm<Values>({
    initialValues: initial(quota),
    validateInputOnBlur: true,
    validate: {
      userName: (v, all) =>
        all.fixed || all.userDefault || all.shape === 'client-id' || v.trim()
          ? null
          : 'Enter the name, or choose the default.',
      clientName: (v, all) =>
        all.fixed || all.clientDefault || !['client-id', 'user-client-id'].includes(all.shape) || v.trim()
          ? null
          : 'Enter the client id, or choose the default.',
      limits: Object.fromEntries(
        QUOTA_KEYS.map((k) => [
          k.key,
          (v: string) =>
            !v.trim() || NUMBER.test(v.trim())
              ? null
              : `${k.label} is a number${isByteRate(k.key) ? ', in the unit beside it' : ` of ${k.unit}`}, such as 2.5.`,
        ]),
      ),
    },
  });
  useEffect(() => {
    if (opened) {
      form.setValues(initial(quota));
      form.resetDirty();
      form.clearErrors();
    }
    // The form is rebuilt only when the dialog opens for another quota.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [opened, quota]);
  useEffect(() => {
    const mine = serverErrors(error);
    if (Object.keys(mine).length > 0) form.setErrors(mine);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [error]);

  const v = form.values;
  const submit = form.onSubmit((values) => {
    const change = changeOf(values, quota);
    if (Object.keys(change.set).length === 0 && change.remove.length === 0) {
      form.setFieldError('limits.producer_byte_rate', 'Nothing has changed yet. Change a limit, or close this.');
      return;
    }
    onReview(change);
  }, focusFirstInvalid(form.getInputNode));
  const showsClient = v.shape === 'client-id' || v.shape === 'user-client-id';
  const showsUser = v.shape !== 'client-id';
  const nameLabel = v.shape === 'ip' ? 'Address' : 'User name';

  return (
    <ConfirmDialog
      scroll="dialog"
      opened={opened}
      onClose={onClose}
      title={quota ? `Change the quota of ${capital(quota.label)}` : 'New quota'}
      confirmLabel="Review change"
      pending={pending}
      size="lg"
      onConfirm={() => submit()}
      consequence={
        <Stack gap="sm">
          <Text size="sm">Nothing is changed yet: you review what the change does before it is applied.</Text>
          {quota ? (
            <Text size="sm">Applies to {capital(entityWords(quota.entity))}.</Text>
          ) : (
            <>
              <Select
                label="Applies to"
                data={SHAPES}
                allowDeselect={false}
                value={v.shape}
                onChange={(value) => form.setFieldValue('shape', (value ?? 'user') as Shape)}
              />
              {showsUser ? (
                <>
                  <TextInput
                    label={nameLabel}
                    disabled={v.userDefault}
                    data-autofocus
                    {...form.getInputProps('userName')}
                  />
                  <Checkbox
                    label="The default: everyone without a quota of its own"
                    {...form.getInputProps('userDefault', { type: 'checkbox' })}
                  />
                </>
              ) : null}
              {showsClient ? (
                <>
                  <TextInput label="Client id" disabled={v.clientDefault} {...form.getInputProps('clientName')} />
                  <Checkbox
                    label="The default client id"
                    {...form.getInputProps('clientDefault', { type: 'checkbox' })}
                  />
                </>
              ) : null}
            </>
          )}
          {QUOTA_KEYS.map((k, i) => (
            <Stack key={k.key} gap="xxs">
              <Group align="flex-start" wrap="nowrap" gap="sm">
                <TextInput
                  label={k.label}
                  description={limitHint(k, quota)}
                  inputMode="decimal"
                  autoComplete="off"
                  inputWrapperOrder={['label', 'input', 'description', 'error']}
                  data-autofocus={quota && i === 0 ? true : undefined}
                  style={{ flex: 1 }}
                  {...form.getInputProps(`limits.${k.key}`)}
                />
                {isByteRate(k.key) ? (
                  <Select
                    label="Unit"
                    aria-label={`Unit of ${k.label}`}
                    data={BYTE_UNITS.map((u) => u.unit)}
                    allowDeselect={false}
                    w="8rem"
                    {...form.getInputProps(`units.${k.key}`)}
                  />
                ) : null}
              </Group>
              {quota && k.key in quota.limits ? (
                <Text size="xs" c="dimmed">
                  Empty the field to remove this limit.
                </Text>
              ) : null}
            </Stack>
          ))}
          {error && Object.keys(serverErrors(error)).length === 0 ? (
            <ErrorState variant="inline" error={error} />
          ) : null}
        </Stack>
      }
    />
  );
}
