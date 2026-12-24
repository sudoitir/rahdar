import { useState } from 'react';
import { IconChevronDown, IconChevronRight } from '@tabler/icons-react';
import {
  Button,
  Collapse,
  Group,
  Modal,
  NumberInput,
  Radio,
  SimpleGrid,
  Stack,
  Switch,
  Text,
  TextInput,
} from '@mantine/core';
import { useForm } from '@mantine/form';

import { useCreateRule } from '../../kernel/auth/useCreateRule.ts';
import { kindOfRole } from '../../kernel/api/resourceId.ts';
import { nameRule, nameRuleProblem, useCluster, useCreationRules, useRoleIds } from '../clusters/index.ts';
import { useCreateSubscription, type CreateSubscriptionRequest, type LifecycleOutcomeView } from './api.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { ICON } from '../../ui/icons.ts';
import { focusFirstInvalid, serverFieldErrors } from '../../ui/formErrors.ts';
import { heldOf } from '../../ui/held.ts';
import { NodeOutcomeSummary } from '../../ui/NodeOutcomeSummary.tsx';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { DestinationPicker } from './DestinationPicker.tsx';

const CREATE: ActionVerb = { verb: 'Create', past: 'Created', progressive: 'Creating' };

/** Only the fields that identify the subscription are required; the rest have broker defaults. */
interface FormState {
  destination: string;
  name: string;
  routingType: 'ANYCAST' | 'MULTICAST';
  durable: boolean;
  filter: string;
  maxConsumers: number | string;
  purgeOnNoConsumers: boolean;
  exclusive: boolean;
  ringSize: number | string;
}

const EMPTY: FormState = {
  destination: '',
  name: '',
  routingType: 'ANYCAST',
  durable: true,
  filter: '',
  maxConsumers: '',
  purgeOnNoConsumers: false,
  exclusive: false,
  ringSize: '',
};

const FIELDS = Object.keys(EMPTY);
/**
 * Create a subscription across every live node of a cluster.
 *
 * <p>Previews before it acts: the operator sees which nodes will be targeted, in
 * the same summary component the result is rendered with, so the two are
 * comparable. Creation is not destructive, so there is no typed confirmation —
 * the preview is the safety step.
 */
export function CreateSubscriptionForm({
  clusterId,
  opened,
  onClose,
  name = '',
}: Readonly<{
  clusterId: string;
  opened: boolean;
  onClose: () => void;
  name?: string;
}>) {
  const [preview, setPreview] = useState<LifecycleOutcomeView | null>(null);
  const [result, setResult] = useState<LifecycleOutcomeView | null>(null);
  const [advanced, setAdvanced] = useState(false);

  const create = useCreateSubscription(clusterId);
  const cluster = useCluster(clusterId);
  const kinds = cluster.data?.kinds;
  // A system whose subscriptions bind to no destination (an ActiveMQ Classic queue) takes just a name; an unknown
  // system is asked for the whole form, as before.
  const system = cluster.data?.system?.id;
  const bound = system === undefined || system === 'artemis';
  const ids = useRoleIds(clusterId);
  const rules = useCreationRules(clusterId, opened);
  const subscriptionRule = useCreateRule(clusterId, 'subscription');
  const destinationRule = useCreateRule(clusterId, 'destination');
  const form = useForm<FormState>({
    initialValues: { ...EMPTY, name },
    validateInputOnBlur: true,
    // The names are checked against the patterns the caller may create under as they are typed.
    validateInputOnChange: ['destination', 'name'],
    validate: {
      destination: (value) => {
        if (!bound) return null;
        return value.trim() ? destinationRule.problem(value) : 'Name a destination.';
      },
      name: (value) =>
        value.trim() ? (subscriptionRule.problem(value) ?? nameRuleProblem(rules, value)) : 'Name the subscription.',
    },
    // What was previewed or created no longer describes the form once a field changes.
    onValuesChange: () => {
      setPreview(null);
      setResult(null);
    },
  });
  const hasErrors = Object.keys(form.errors).length > 0;

  const body = (values: FormState): CreateSubscriptionRequest => ({
    kind: kindOfRole(kinds, 'SUBSCRIPTION'),
    name: values.name.trim(),
    ...(bound ? { destination: ids.destination(values.destination.trim()) } : {}),
    attributes: bound
      ? {
          routingType: values.routingType,
          durable: values.durable,
          filter: values.filter.trim() || undefined,
          maxConsumers: values.maxConsumers === '' ? undefined : Number(values.maxConsumers),
          purgeOnNoConsumers: values.purgeOnNoConsumers,
          exclusive: values.exclusive,
          ringSize: values.ringSize === '' ? undefined : Number(values.ringSize),
          autoCreateAddress: true,
        }
      : undefined,
  });

  const submit = (dryRun: boolean) =>
    form.onSubmit(
      (values) =>
        create.mutate(
          { body: body(values), dryRun },
          {
            onSuccess: (outcome) => {
              if (outcome.dryRun) setPreview(outcome);
              else setResult(outcome);
            },
            onError: (error) => {
              if (heldOf(error)) {
                notify.settle(error, {
                  action: CREATE,
                  subject: `subscription ${values.name.trim()}`,
                  cause: error.message,
                  next: '',
                  onHeld: close,
                });
                return;
              }
              form.setErrors(serverFieldErrors(error, FIELDS));
            },
          },
        ),
      focusFirstInvalid(form.getInputNode),
    );

  const close = () => {
    form.reset();
    setPreview(null);
    setResult(null);
    setAdvanced(false);
    create.reset();
    onClose();
  };

  return (
    <Modal opened={opened} onClose={close} title="New subscription" size="lg">
      <form noValidate onSubmit={submit(false)}>
        <Stack gap="md">
          {/* Both are needed and everything else has a default, so neither is starred. */}
          <SimpleGrid cols={bound ? 2 : 1} spacing="lg">
            {bound ? (
              <DestinationPicker
                clusterId={clusterId}
                {...form.getInputProps('destination')}
                value={form.values.destination}
                label="Destination"
                description={destinationRule.restriction ?? undefined}
                unknownHint="New: it is created with the subscription."
              />
            ) : null}
            <TextInput
              label="Name"
              description={[subscriptionRule.restriction, nameRule(rules)].filter(Boolean).join(' ') || undefined}
              {...form.getInputProps('name')}
              required
              withAsterisk={false}
            />
          </SimpleGrid>

          {bound ? (
            <>
              <Radio.Group
                label="Routing type"
                description="Anycast gives each message to one subscription of the destination, multicast to every one. It cannot be changed later."
                {...form.getInputProps('routingType')}
              >
                <SimpleGrid cols={2} spacing="lg" mt="sm">
                  <Radio value="ANYCAST" label="Anycast" />
                  <Radio value="MULTICAST" label="Multicast" />
                </SimpleGrid>
              </Radio.Group>

              <Switch
                label="Durable"
                description="Kept when the broker restarts; without it the subscription and its messages are lost."
                {...form.getInputProps('durable', { type: 'checkbox' })}
              />

              <div>
                <Button
                  variant="default"
                  size="xs"
                  leftSection={
                    advanced ? (
                      <IconChevronDown size={ICON.sm} aria-hidden />
                    ) : (
                      <IconChevronRight size={ICON.sm} aria-hidden />
                    )
                  }
                  onClick={() => setAdvanced((a) => !a)}
                  aria-expanded={advanced}
                >
                  More options
                </Button>
                <Collapse expanded={advanced}>
                  <Stack gap="sm" mt="sm">
                    <TextInput
                      label="Filter"
                      description="A JMS selector"
                      placeholder="colour = 'red'"
                      {...form.getInputProps('filter')}
                    />
                    <NumberInput
                      label="Max consumers"
                      description="-1 for no limit"
                      {...form.getInputProps('maxConsumers')}
                      allowDecimal={false}
                      min={-1}
                    />
                    <NumberInput
                      label="Ring size"
                      description="Keeps only the newest; -1 for no limit"
                      {...form.getInputProps('ringSize')}
                      allowDecimal={false}
                      min={-1}
                    />
                    <Switch
                      label="Purge when the last consumer disconnects"
                      {...form.getInputProps('purgeOnNoConsumers', { type: 'checkbox' })}
                    />
                    <Switch label="Exclusive" {...form.getInputProps('exclusive', { type: 'checkbox' })} />
                  </Stack>
                </Collapse>
              </div>
            </>
          ) : null}

          {create.isError ? <ErrorState error={create.error} variant="inline" /> : null}

          {/* Preview and result share one live region, so a screen reader is told
            the outcome rather than only the sighted operator seeing it. */}
          <div aria-live="polite">
            {preview ? (
              <Stack gap="xs">
                <Text size="xs" c="dimmed">
                  Nothing is created yet. This would happen:
                </Text>
                <NodeOutcomeSummary outcome={preview} />
              </Stack>
            ) : null}
            {result ? <NodeOutcomeSummary outcome={result} /> : null}
          </div>

          <Group justify="space-between">
            {/* Never silently disabled: it stays enabled and validates on activation,
              so the operator finds out what is wrong by trying. */}
            <Text size="xs" c="dimmed">
              {hasErrors ? 'Fix the fields above to continue.' : ''}
            </Text>
            <Group gap="sm">
              <Button variant="default" size="xs" onClick={close}>
                {result ? 'Close' : 'Cancel'}
              </Button>
              <Button
                variant="default"
                size="xs"
                loading={create.isPending && create.variables?.dryRun === true}
                onClick={() => submit(true)()}
              >
                Preview
              </Button>
              <Button
                type="submit"
                size="xs"
                loading={create.isPending && create.variables?.dryRun !== true}
                disabled={result !== null}
              >
                Create subscription
              </Button>
            </Group>
          </Group>
        </Stack>
      </form>
    </Modal>
  );
}
