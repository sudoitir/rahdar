import { Checkbox, Code, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { ConfirmAction } from './ConfirmAction.tsx';
import { focusFirstInvalid } from '../../ui/formErrors.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useAddKey, type PluginTrustView } from './api.ts';
import styles from './Plugins.module.css';

const TRUST: ActionVerb = { verb: 'Trust', past: 'Trusted', progressive: 'Trusting' };

/**
 * Trust the key that signed an upload (ADR-0140). The server takes the key from the stored jar, so
 * what is confirmed here cannot be swapped for another; the installer confirms they compared the
 * fingerprint with the one the publisher publishes. Validated on activation, not by a dead button.
 */
export function TrustKeyDialog({
  opened,
  onClose,
  sha256,
  trust,
  returnTo,
  onTrusted,
}: Readonly<{
  opened: boolean;
  onClose: () => void;
  sha256: string;
  trust: PluginTrustView;
  returnTo: string;
  onTrusted: () => void;
}>) {
  const add = useAddKey();
  const form = useForm({
    initialValues: { name: '', compared: false },
    validateInputOnBlur: true,
    validate: {
      name: (v) => (v.trim() ? null : 'Give the key a name, such as the publisher.'),
      compared: (v) => (v ? null : 'Confirm you compared the fingerprint.'),
    },
  });

  const submit = form.onSubmit(({ name }) => {
    add.mutate(
      { name: name.trim(), upload: sha256 },
      {
        onSuccess: () => {
          notify.succeeded({ action: TRUST, subject: `the key of ${trust.subject ?? 'this publisher'}` });
          form.reset();
          onTrusted();
          onClose();
        },
      },
    );
  }, focusFirstInvalid(form.getInputNode));

  return (
    <ConfirmAction
      opened={opened}
      onClose={onClose}
      title="Trust this publisher's key"
      confirmLabel="Trust this key"
      pending={add.isPending}
      error={add.error}
      returnTo={returnTo}
      onConfirm={() => submit()}
    >
      <Stack gap="sm">
        <Text size="sm">
          Every plugin signed with this key counts as verified, future versions included, until you remove it under
          Trusted keys.
        </Text>
        <Stack gap="xs">
          <Text size="sm">Fingerprint</Text>
          <Code className={styles.fingerprint}>{trust.fingerprint}</Code>
          <Text size="sm">Certificate subject: {trust.subject ?? 'none'}</Text>
        </Stack>
        <TextInput
          label="Key name"
          description="How it is listed under Trusted keys"
          {...form.getInputProps('name')}
          data-autofocus
          autoComplete="off"
        />
        <Checkbox
          {...form.getInputProps('compared', { type: 'checkbox' })}
          label="I compared this fingerprint with the one the publisher publishes"
        />
      </Stack>
    </ConfirmAction>
  );
}
