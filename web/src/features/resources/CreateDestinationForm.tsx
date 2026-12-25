import { useState } from 'react';
import { Checkbox, Stack, Text, TextInput } from '@mantine/core';
import { useForm } from '@mantine/form';

import { kindOfRole } from '../../kernel/api/resourceId.ts';
import { nameRule, nameRuleProblem, useCluster, useCreationRules } from '../clusters/index.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { heldOf } from '../../ui/held.ts';
import { appliedEverywhere } from '../../ui/nodeOutcome.ts';
import { NodeOutcomeSummary } from '../../ui/NodeOutcomeSummary.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useCreateDestination, type LifecycleOutcomeView } from './api.ts';

const CREATE: ActionVerb = { verb: 'Create', past: 'Created', progressive: 'Creating' };

const ROUTING_TYPES = [
  { value: 'ANYCAST', label: 'Anycast', description: 'Each message goes to one queue: point to point.' },
  {
    value: 'MULTICAST',
    label: 'Multicast',
    description: 'Each message goes to every queue bound to it: publish and subscribe.',
  },
] as const;

interface FormState {
  name: string;
  routingTypes: string[];
}

const FIELDS = ['name', 'routingTypes'];

/**
 * The create-destination dialog (`destinations.create`): the form, then a review of what the broker would do, then the
 * create. `routing` asks for the routing types of a system that routes by them (Artemis addresses); without it the
 * destination is only a name (an ActiveMQ Classic topic, created durable).
 */
export function CreateDestinationForm({
  clusterId,
  opened,
  onClose,
  routing,
  name: startName = '',
}: Readonly<{ clusterId: string; opened: boolean; onClose: () => void; routing: boolean; name?: string }>) {
  const kinds = useCluster(clusterId).data?.kinds;
  const label = kinds?.find((k) => k.resourceClass === 'DESTINATION')?.label.singular;
  const noun = routing || !label ? 'destination' : label.toLowerCase();
  const [step, setStep] = useState<'form' | 'review'>('form');
  const [preview, setPreview] = useState<LifecycleOutcomeView | null>(null);
  const [result, setResult] = useState<LifecycleOutcomeView | null>(null);
  const create = useCreateDestination(clusterId);
  const rules = useCreationRules(clusterId, opened);
  const form = useForm<FormState>({
    initialValues: { name: startName, routingTypes: ['ANYCAST'] },
    validateInputOnBlur: true,
    validate: {
      name: (v) =>
        v.trim()
          ? /\s/.test(v.trim())
            ? 'A name has no spaces.'
            : nameRuleProblem(rules, v)
          : `Enter the name of the ${noun}.`,
      routingTypes: (v) => (routing && v.length === 0 ? 'Choose at least one routing type.' : null),
    },
  });

  const body = (values: FormState) => ({
    kind: kindOfRole(kinds, 'DESTINATION'),
    name: values.name.trim(),
    attributes: routing ? { routingTypes: values.routingTypes.join(',') } : {},
  });
  const name = form.values.name.trim();
  const subject = `${noun} "${name}"`;

  const finish = () => {
    form.reset();
    setStep('form');
    setPreview(null);
    setResult(null);
    create.reset();
    onClose();
  };
  const back = () => {
    create.reset();
    setPreview(null);
    setStep('form');
  };

  const review = form.onSubmit(
    (values) =>
      create.mutate(
        { body: body(values), dryRun: true },
        {
          onSuccess: (outcome) => {
            setPreview(outcome);
            setStep('review');
          },
          onError: (error) => form.setErrors(serverFieldErrors(error, FIELDS)),
        },
      ),
    focusFirstInvalid(form.getInputNode),
  );

  const apply = () =>
    create.mutate(
      { body: body(form.values), dryRun: false },
      {
        onSuccess: (outcome) => {
          setResult(outcome);
          if (appliedEverywhere(outcome)) notify.succeeded({ action: CREATE, subject });
          else {
            const reached = outcome.nodes.filter((n) => n.status === 'APPLIED' || n.status === 'ALREADY').length;
            notify.partial({
              action: CREATE,
              subject,
              reached: `${reached} of ${outcome.nodes.length} nodes`,
              next: outcome.nodes.some((n) => n.status === 'IN_DOUBT')
                ? 'A node did not confirm it, so it may exist there. Check before creating it again.'
                : 'Read the per-node result in the dialog, then create it again on the nodes that refused.',
            });
          }
        },
        onError: (error) => {
          if (heldOf(error)) {
            notify.settle(error, { action: CREATE, subject, cause: error.message, next: '', onHeld: finish });
          }
        },
      },
    );

  const inForm = create.isPending && create.variables?.dryRun === true;
  const applying = create.isPending && create.variables?.dryRun === false;
  const refusal = create.isError && !heldOf(create.error) ? create.error : null;

  return (
    <>
      <ConfirmDialog
        opened={opened && step === 'form'}
        onClose={finish}
        title={`Create a ${noun}`}
        align="top"
        confirmLabel={`Preview the ${noun}`}
        pending={inForm}
        onConfirm={() => review()}
        consequence={
          <Stack gap="sm">
            <TextInput
              label="Name"
              description={
                nameRule(rules) ??
                (routing
                  ? 'The address clients send to, such as orders.created.'
                  : `The ${noun} clients publish to, such as orders.created.`)
              }
              data-autofocus
              {...form.getInputProps('name')}
            />
            {routing ? (
              <Checkbox.Group label="Routing types" {...form.getInputProps('routingTypes')}>
                <Stack gap="xs" mt="xs">
                  {ROUTING_TYPES.map((t) => (
                    <Checkbox key={t.value} value={t.value} label={t.label} description={t.description} />
                  ))}
                </Stack>
              </Checkbox.Group>
            ) : (
              <Text size="xs" c="dimmed">
                Classic creates the {noun} durable.
              </Text>
            )}
            {refusal && step === 'form' ? <ErrorState error={refusal} variant="inline" /> : null}
            <Text size="xs" c="dimmed">
              Nothing is created yet: the next step shows what the broker would do.
            </Text>
          </Stack>
        }
      />
      <ConfirmDialog
        opened={opened && step === 'review'}
        onClose={result ? finish : back}
        title={`Create ${noun} ${name}`}
        confirmLabel={`Create the ${noun}`}
        dismissLabel="Back"
        pending={applying}
        onConfirm={apply}
        result={result ? <NodeOutcomeSummary outcome={result} /> : undefined}
        consequence={
          <Stack gap="sm">
            {preview ? <NodeOutcomeSummary outcome={preview} /> : null}
            <Text size="sm">Nothing has been created yet.</Text>
            {refusal && step === 'review' ? <ErrorState error={refusal} variant="inline" /> : null}
          </Stack>
        }
      />
    </>
  );
}
