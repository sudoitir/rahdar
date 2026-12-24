import { Button, Group, Modal, Select, Stack, Textarea, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { kafkaSubscriptionRefusal } from '../../kernel/auth/kindVerbs.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { nameRule, nameRuleProblem, useCreationRules, type ClusterSummary } from '../clusters/index.ts';
import { KindField } from '../../ui/KindField.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { useAsk, useMyTeams, type RequestView } from './api.ts';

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

/** The kinds access can be asked for: everything with a name of its own. */
const accessible = (cluster: ClusterSummary | undefined) =>
  (cluster?.kinds ?? []).filter((k) => k.resourceClass in FEATURES);

const WANTS = [
  { value: 'new' as const, label: 'Something new' },
  { value: 'access' as const, label: 'Access to an existing one' },
];

/** A share is made for the name as a pattern, so it must name one thing. */
const oneName = (v: string) =>
  /[*#]/.test(v)
    ? 'Name one topic or queue, without wildcards.'
    : v.split('.').includes('')
      ? 'Separate words with a single dot.'
      : null;

/** Asks for a topic or a queue, or for a team's access to one; those who may help are told. */
export function AskDialog({
  clusters,
  clusterId,
  kind,
  access,
  name,
  onClose,
  onSent,
}: Readonly<{
  clusters: readonly ClusterSummary[];
  clusterId?: string;
  kind?: string;
  access?: boolean;
  name?: string;
  onClose: () => void;
  onSent: (request: RequestView) => void;
}>) {
  const ask = useAsk();
  const kindsFor = (wants: 'new' | 'access', cluster: ClusterSummary | undefined) =>
    wants === 'access' ? accessible(cluster) : askable(cluster);
  const start = access ? 'access' : 'new';
  const offeredFor = (wants: 'new' | 'access') => clusters.filter((c) => kindsFor(wants, c).length > 0);
  const startOffered = offeredFor(start);
  const first =
    startOffered.find((c) => c.id === clusterId) ?? (startOffered.length === 1 ? startOffered[0] : undefined);
  const firstKinds = kindsFor(start, first);
  const form = useForm({
    initialValues: {
      wants: start as 'new' | 'access',
      teamId: null as string | null,
      clusterId: first?.id ?? '',
      kind: firstKinds.find((k) => k.id === kind)?.id ?? firstKinds[0]?.id ?? '',
      name: name ?? '',
      reason: '',
    },
    validateInputOnBlur: true,
    validate: {
      clusterId: (v) => (v ? null : 'Choose the cluster.'),
      kind: (v) => (v ? null : 'Choose what you need.'),
      name: (v, all): string | null => {
        if (!v.trim()) return 'Enter the name you need.';
        return all.wants === 'access' ? oneName(v.trim()) : nameRuleProblem(rules, v);
      },
      teamId: (v, all) =>
        all.wants === 'access' && !v && (teams.data?.length ?? 0) > 1 ? 'Choose the team it is for.' : null,
      reason: (v) => (v.trim() ? null : 'Say what it is for.'),
    },
  });
  const forAccess = form.values.wants === 'access';
  const teams = useMyTeams(forAccess);
  const rules = useCreationRules(form.values.clusterId, form.values.clusterId !== '' && !forAccess);
  const offered = offeredFor(form.values.wants);
  const kinds = kindsFor(
    form.values.wants,
    offered.find((c) => c.id === form.values.clusterId),
  );
  const teamless = forAccess && teams.data?.length === 0;
  const change = (wants: 'new' | 'access') => {
    const next = offeredFor(wants).find((c) => c.id === form.values.clusterId);
    const same = kindsFor(wants, next).find((k) => k.id === form.values.kind);
    form.setFieldValue('wants', wants);
    form.setFieldValue('clusterId', next?.id ?? '');
    form.setFieldValue('kind', (same ?? kindsFor(wants, next)[0])?.id ?? '');
    form.clearErrors();
    ask.reset();
  };
  const submit = form.onSubmit(
    ({ wants, teamId, ...v }) =>
      ask.mutate(
        {
          ...v,
          name: v.name.trim(),
          reason: v.reason.trim(),
          ...(wants === 'access' ? { access: true, ...(teamId ? { teamId } : {}) } : {}),
        },
        {
          onSuccess: (sent) => {
            notify.succeeded({ action: SEND, subject: `the request for ${sent.name}` });
            onSent(sent);
          },
          onError: (error) =>
            form.setErrors(serverFieldErrors(error, ['clusterId', 'kind', 'name', 'reason', 'teamId'])),
        },
      ),
    focusFirstInvalid(form.getInputNode),
  );

  return (
    <Modal opened onClose={onClose} title="New request">
      <form noValidate onSubmit={submit}>
        <Stack gap="md">
          <KindField label="What you ask for" data={WANTS} value={form.values.wants} onChange={change} />
          {teamless ? (
            <Notice title="You are in no team" tone="warning">
              Access is given to a team. Ask an administrator to add you to one.
            </Notice>
          ) : null}
          <Select
            label="Cluster"
            data={offered.map((c) => ({ value: c.id, label: c.name }))}
            searchable
            allowDeselect={false}
            {...form.getInputProps('clusterId')}
            value={form.values.clusterId || null}
            onChange={(id) => {
              form.setFieldValue('clusterId', id ?? '');
              form.setFieldValue(
                'kind',
                kindsFor(
                  form.values.wants,
                  offered.find((c) => c.id === id),
                )[0]?.id ?? '',
              );
              form.clearFieldError('name');
            }}
          />
          {kinds.length > 1 ? (
            <Select
              label="Kind"
              data={kinds.map((k) => ({ value: k.id, label: k.label.singular }))}
              allowDeselect={false}
              {...form.getInputProps('kind')}
            />
          ) : null}
          <TextInput
            label="Name"
            description={forAccess ? undefined : nameRule(rules)}
            maxLength={255}
            data-autofocus
            {...form.getInputProps('name')}
          />
          {forAccess && (teams.data?.length ?? 0) > 1 ? (
            <Select
              label="For your team"
              data={teams.data?.map((t) => ({ value: t.id, label: t.name }))}
              allowDeselect={false}
              {...form.getInputProps('teamId')}
            />
          ) : null}
          <Textarea
            label="What it is for"
            autosize
            minRows={3}
            maxRows={8}
            maxLength={1000}
            {...form.getInputProps('reason')}
          />
          <div aria-live="polite">
            {ask.isError ? <ErrorState error={ask.error} variant="inline" /> : null}
            {forAccess && teams.isError ? (
              <ErrorState error={teams.error} variant="inline" onRetry={() => void teams.refetch()} />
            ) : null}
          </div>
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
