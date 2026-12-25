import { Checkbox, NumberInput, PasswordInput, Select, Textarea, TextInput } from '@mantine/core';
import type { UseFormReturnType } from '@mantine/form';

import { CertificateField } from '../CertificateField.tsx';
import classes from '../Clusters.module.css';
import type { PluginClusterField, PluginClusterKind } from './api.ts';
import { fieldKey, fieldPath, shownFields, SIGN_IN, type KindValues, type StoredSecrets } from './kindForm.ts';

type Form = UseFormReturnType<KindValues>;

function secretHelp(field: PluginClusterField, stored: StoredSecrets): string | undefined {
  if (stored.lost) {
    return field.required
      ? 'The stored value cannot be opened. Enter it again.'
      : 'The stored value cannot be opened. Enter it again, or leave it empty to go without.';
  }
  return stored.names.includes(field.name) ? 'Stored. Leave it empty to keep it.' : (field.help ?? undefined);
}

function SecretField({
  form,
  field,
  stored,
}: Readonly<{ form: Form; field: PluginClusterField; stored: StoredSecrets }>) {
  const key = fieldKey(field.name);
  const removable = !field.required && stored.names.includes(field.name);
  const dropped = form.values.dropped[key] ?? false;
  return (
    <>
      <PasswordInput
        label={field.label}
        description={secretHelp(field, stored)}
        required={field.required && !stored.names.includes(field.name)}
        autoComplete="new-password"
        disabled={dropped}
        {...form.getInputProps(fieldPath(field.name))}
      />
      {removable ? (
        <Checkbox
          className={classes.choiceNote}
          label={`Remove the stored ${field.label.toLowerCase()}`}
          checked={dropped}
          onChange={(event) => {
            form.setFieldValue(fieldPath(field.name), '');
            form.setFieldValue(`dropped.${key}`, event.currentTarget.checked);
          }}
        />
      ) : null}
    </>
  );
}

/** One field of a kind, drawn by what it takes. Its words are the plugin's and are shown as text. */
function KindField({
  form,
  field,
  stored,
}: Readonly<{ form: Form; field: PluginClusterField; stored: StoredSecrets }>) {
  if (field.secret) return <SecretField form={form} field={field} stored={stored} />;
  const path = fieldPath(field.name);
  const shared = { label: field.label, description: field.help ?? undefined, required: field.required };
  if (field.name === 'auth.tokenCertificate') return <CertificateField {...shared} {...form.getInputProps(path)} />;
  switch (field.type) {
    case 'boolean':
      return (
        <Checkbox
          label={field.label}
          description={shared.description}
          {...form.getInputProps(path, { type: 'checkbox' })}
        />
      );
    case 'number':
      return <NumberInput {...shared} clampBehavior="none" {...form.getInputProps(path)} />;
    case 'select':
      return <Select {...shared} data={field.options} clearable={!field.required} {...form.getInputProps(path)} />;
    case 'textarea':
    case 'json':
      return (
        <Textarea
          {...shared}
          autosize
          minRows={3}
          maxRows={12}
          spellCheck={field.type === 'textarea'}
          classNames={field.type === 'json' ? { input: classes.mono } : undefined}
          {...form.getInputProps(path)}
        />
      );
    default:
      return (
        <TextInput
          {...shared}
          spellCheck={false}
          description={shared.description ?? (field.type === 'duration' ? 'Such as 30s, 5m or 1h.' : undefined)}
          {...form.getInputProps(path)}
        />
      );
  }
}

/**
 * The connection of a cluster whose kind a plugin adds, drawn from the fields the plugin declares: first where the
 * service is, then the sign-in Rahdar applies, then its certificate.
 */
export function KindFields({
  kind,
  form,
  stored,
}: Readonly<{ kind: PluginClusterKind; form: Form; stored: StoredSecrets }>) {
  const { signIn, own } = shownFields(kind, form.values);
  return (
    <>
      {own.map((field) => (
        <KindField key={field.name} form={form} field={field} stored={stored} />
      ))}
      {kind.auth.length > 1 ? (
        <Select
          label="Sign-in"
          data={kind.auth.map(({ type }) => ({ value: type, label: SIGN_IN[type] ?? type }))}
          allowDeselect={false}
          {...form.getInputProps('authType')}
        />
      ) : null}
      {signIn.map((field) => (
        <KindField key={field.name} form={form} field={field} stored={stored} />
      ))}
      {kind.tls ? (
        <CertificateField
          {...form.getInputProps('certificate')}
          {...(form.values.authType === 'client-certificate'
            ? { required: true, description: 'It signs in to the service. It needs its private key.' }
            : {})}
        />
      ) : null}
    </>
  );
}
