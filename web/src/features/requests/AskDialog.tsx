import { Button, Group, Modal, Select, Stack, Textarea, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { kafkaSubscriptionRefusal } from '../../kernel/auth/kindVerbs.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { nameRule, nameRuleProblem, useCreationRules, type ClusterSummary } from '../clusters/index.ts';
import { useAsk, type RequestView } from './api.ts';

const SEND: ActionVerb = { verb: 'Send', past: 'Sent', progressive: 'Sending' };

const FEATURES: Record<string, string> = {
  DESTINATION: FEATURE.destinationsManage,
  SUBSCRIPTION: FEATURE.subscriptionsManage,
};

/** The kinds a person can ask for: those that can be created on the cluster. */
const askable = (cluster: ClusterSummary | undefined) =>
  (cluster?.kinds ?? []).filter((k) => {
    const feature = FEATURES[k.resourceClass];
    if (!cluster || !feature || !k.verbs.includes('create')) return false;
    const state = cluster.features?.[feature];
    return (
      state !== 'NOT_APPLICABLE' && state !== 'UNAVAILABLE' && !kafkaSubscriptionRefusal(cluster.system, k, 'create')
    );
  });

/** Asks for a topic or a queue; those who may create the name are told. */
export function AskDialog({
  clusters,
  clusterId,
  kind,
  onClose,
  onSent,
}: Readonly<{
  clusters: readonly ClusterSummary[];
  clusterId?: string;
  kind?: string;
  onClose: () => void;
  onSent: (request: RequestView) => void;
}>) {
  const ask = useAsk();
  const offered = clusters.filter((c) => askable(c).length > 0);
  const first = offered.find((c) => c.id === clusterId) ?? (offered.length === 1 ? offered[0] : undefined);
  const firstKinds = askable(first);
  const form = useForm({
    initialValues: {
      clusterId: first?.id ?? '',
      kind: firstKinds.find((k) => k.id === kind)?.id ?? firstKinds[0]?.id ?? '',
      name: '',
      reason: '',
    },
    validateInputOnBlur: true,
    validate: {
      clusterId: (v) => (v ? null : 'Choose the cluster.'),
      kind: (v) => (v ? null : 'Choose what you need.'),
      name: (v): string | null => (v.trim() ? nameRuleProblem(rules, v) : 'Enter the name you need.'),
      reason: (v) => (v.trim() ? null : 'Say what it is for.'),
    },
  });
  const rules = useCreationRules(form.values.clusterId, form.values.clusterId !== '');
  const kinds = askable(offered.find((c) => c.id === form.values.clusterId));
  const submit = form.onSubmit(
    (v) =>
      ask.mutate(
        { ...v, name: v.name.trim(), reason: v.reason.trim() },
        {
          onSuccess: (sent) => {
            notify.succeeded({ action: SEND, subject: `the request for ${sent.name}` });
            onSent(sent);
          },
          onError: (error) => form.setErrors(serverFieldErrors(error, ['clusterId', 'kind', 'name', 'reason'])),
        },
      ),
    focusFirstInvalid(form.getInputNode),
  );

  return (
    <Modal opened onClose={onClose} title="New request">
      <form noValidate onSubmit={submit}>
        <Stack gap="md">
          <Select
            label="Cluster"
            data={offered.map((c) => ({ value: c.id, label: c.name }))}
            searchable
            allowDeselect={false}
            {...form.getInputProps('clusterId')}
            value={form.values.clusterId || null}
            onChange={(id) => {
              form.setFieldValue('clusterId', id ?? '');
              form.setFieldValue('kind', askable(offered.find((c) => c.id === id))[0]?.id ?? '');
              form.clearFieldError('name');
            }}
          />
          {kinds.length > 1 ? (
            <Select
              label="What you need"
              data={kinds.map((k) => ({ value: k.id, label: k.label.singular }))}
              allowDeselect={false}
              {...form.getInputProps('kind')}
            />
          ) : null}
          <TextInput
            label="Name"
            description={nameRule(rules)}
            maxLength={255}
            data-autofocus
            {...form.getInputProps('name')}
          />
          <Textarea
            label="What it is for"
            autosize
            minRows={3}
            maxRows={8}
            maxLength={1000}
            {...form.getInputProps('reason')}
          />
          <div aria-live="polite">{ask.isError ? <ErrorState error={ask.error} variant="inline" /> : null}</div>
          <Group justify="flex-end" gap="sm">
            <Button variant="default" size="xs" onClick={onClose}>
              Cancel
            </Button>
            <Button type="submit" size="xs" loading={ask.isPending}>
              Send request
            </Button>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
