import { Button, FileButton, PasswordInput, Stack, Text, Textarea, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { DialogActions } from '../../ui/DialogActions.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { useRevalidatePairs } from '../../ui/formPairs.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useSaveCertificate, type CertificateView } from './certificates.ts';

const ADD: ActionVerb = { verb: 'Add', past: 'Added', progressive: 'Adding' };
const REPLACE: ActionVerb = { verb: 'Replace', past: 'Replaced', progressive: 'Replacing' };

const FIELDS = ['name', 'authorities', 'clientCertificate', 'privateKey', 'privateKeyPassword'] as const;
const PEM_FILES = '.pem,.crt,.cer,.key,application/x-pem-file,application/x-x509-ca-cert';

/** What is asked of one depends on the others. */
const PAIRS: [string, string][] = [
  ['authorities', 'clientCertificate'],
  ['clientCertificate', 'privateKey'],
  ['authorities', 'privateKey'],
];

type Field = 'authorities' | 'clientCertificate' | 'privateKey';

/** A certificate's content: whom it trusts, who it is, or both. Replacing gives all of it again. */
export function CertificateForm({
  certificate,
  onDone,
}: Readonly<{ certificate: CertificateView | null; onDone: () => void }>) {
  const save = useSaveCertificate(certificate?.id ?? null);
  const form = useForm({
    initialValues: { name: '', authorities: '', clientCertificate: '', privateKey: '', privateKeyPassword: '' },
    validateInputOnBlur: true,
    validate: {
      name: (v) => (certificate !== null || v.trim() ? null : 'Give the certificate a name.'),
      authorities: (v, all) =>
        v.trim() || all.clientCertificate.trim() || all.privateKey.trim()
          ? null
          : "Give the authorities' certificates, a client certificate, or both.",
      clientCertificate: (v, all) =>
        !v.trim() && all.privateKey.trim() ? 'Give the certificate this key belongs to.' : null,
      // One file may hold both, as openssl pkcs12 writes it.
      privateKey: (v, all) =>
        !v.trim() && all.clientCertificate.trim() && !all.clientCertificate.includes('PRIVATE KEY-----')
          ? "Give the certificate's private key."
          : null,
    },
  });

  useRevalidatePairs(form, PAIRS);

  const submit = form.onSubmit((values) => {
    const name = certificate?.name ?? values.name.trim();
    save.mutate(
      {
        name,
        content: {
          authorities: values.authorities.trim() || null,
          clientCertificate: values.clientCertificate.trim() || null,
          privateKey: values.privateKey.trim() || null,
          privateKeyPassword: values.privateKeyPassword || null,
        },
      },
      {
        onSuccess: () => {
          notify.succeeded({ action: certificate === null ? ADD : REPLACE, subject: `certificate ${name}` });
          onDone();
        },
        onError: (error) => form.setErrors(serverFieldErrors(error, FIELDS)),
      },
    );
  }, focusFirstInvalid(form.getInputNode));

  const pem = (field: Field, label: string, description: string) => (
    <Stack gap="xs" align="stretch">
      <Textarea
        label={label}
        description={description}
        placeholder="Paste PEM text"
        autosize
        minRows={3}
        maxRows={8}
        spellCheck={false}
        autoComplete="off"
        {...form.getInputProps(field)}
      />
      <FileButton
        accept={PEM_FILES}
        inputProps={{ 'aria-label': `${label} file` }}
        onChange={(file) => {
          if (file) void file.text().then((text) => form.setFieldValue(field, text));
        }}
      >
        {(props) => (
          <Button
            {...props}
            aria-label={`Load a file… ${label}`}
            variant="default"
            size="xs"
            style={{ alignSelf: 'flex-start' }}
          >
            Load a file…
          </Button>
        )}
      </FileButton>
    </Stack>
  );

  const used = certificate?.clusters.length ?? 0;
  return (
    <form noValidate onSubmit={submit}>
      <Stack gap="md">
        {certificate === null ? (
          <TextInput label="Name" {...form.getInputProps('name')} data-autofocus required />
        ) : (
          <Text size="sm">
            {used === 0 ? 'No cluster uses it yet.' : `Replacing it connects ${certificate.clusters.join(', ')} again.`}{' '}
            Give everything it should hold, the private key included.
          </Text>
        )}
        {pem('authorities', 'Trusted authorities', "The brokers' certificates must come from one of these.")}
        {pem(
          'clientCertificate',
          'Client certificate',
          'For brokers that ask for one, with its intermediates after it.',
        )}
        {pem('privateKey', 'Private key', 'Stored encrypted and never shown again.')}
        <PasswordInput
          label="Private key password"
          description="Only for an encrypted key. It is not stored."
          autoComplete="new-password"
          {...form.getInputProps('privateKeyPassword')}
        />
        {save.error ? <ErrorState variant="inline" error={save.error} /> : null}
        <DialogActions>
          <Button variant="default" onClick={onDone}>
            Cancel
          </Button>
          <Button type="submit" loading={save.isPending}>
            {certificate === null ? 'Add certificate' : 'Replace certificate'}
          </Button>
        </DialogActions>
      </Stack>
    </form>
  );
}
