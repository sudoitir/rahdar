import { useEffect, useState } from 'react';
import { flushSync } from 'react-dom';
import { useForm } from '@mantine/form';

import { useSlot } from '../../../kernel/slots.ts';
import { focusFirstInvalid } from '../../../ui/formErrors.ts';
import type { ConnectionCheck } from '../api.ts';
import { activeMqConnection, activeMqFieldPath, activeMqProblems, type ActiveMqFields } from '../activemqConnection.ts';
import {
  artemisConnection,
  artemisFieldPath,
  artemisProblems,
  patternOf,
  seedsOf,
  type ArtemisFields,
} from '../artemisConnection.ts';
import { kafkaConnection, kafkaProblems, type KafkaFields } from '../kafkaConnection.ts';
import { rabbitMqConnection, rabbitMqProblems, type RabbitMqFields } from '../rabbitmqConnection.ts';
import { ActiveMqEndpoints } from './endpoints/ActiveMqEndpoints.tsx';
import { AdoptionChoice, ArtemisEndpoints } from './endpoints/ArtemisEndpoints.tsx';
import { KafkaEndpoints } from './endpoints/KafkaEndpoints.tsx';
import { RabbitMqEndpoints } from './endpoints/RabbitMqEndpoints.tsx';
import { activeMqDraft, artemisDraft, kafkaDraft, rabbitMqDraft, type RegisterSearch } from './draft.ts';
import type { IdentityValues, RegistrationDriver, UseRegistration } from './types.ts';

/** The identity every request carries, left out when empty so the server defaults it. */
const identityOf = (v: IdentityValues) => ({
  name: v.name || undefined,
  description: v.description || undefined,
  environmentId: v.environmentId || undefined,
});

function useKafkaRegistration(_: ConnectionCheck | null, prepared: RegisterSearch): RegistrationDriver {
  const form = useForm<KafkaFields & IdentityValues>({
    initialValues: kafkaDraft(prepared),
    validateInputOnBlur: true,
    validate: (values) => kafkaProblems(values),
  });
  const f = form.values;
  return {
    endpoints: <KafkaEndpoints form={form} />,
    nameHint: "Optional. Defaults to the first bootstrap server's host.",
    nodeWord: 'broker',
    identityInput: (path) => form.getInputProps(path),
    valid: Object.keys(kafkaProblems(f)).length === 0,
    signature: JSON.stringify(kafkaConnection(f)),
    request: () => ({ ...identityOf(f), system: 'kafka', connection: kafkaConnection(f) }),
    onSubmit: (run) => form.onSubmit(run, focusFirstInvalid(form.getInputNode)),
    onChecking: () => undefined,
    afterCheck: () => null,
    setFieldError: (field, message) => {
      if (!field.startsWith('bootstrapServers')) return false;
      form.setFieldError('bootstrap', message);
      return true;
    },
  };
}

function useRabbitMqRegistration(_: ConnectionCheck | null, prepared: RegisterSearch): RegistrationDriver {
  const form = useForm<RabbitMqFields & IdentityValues>({
    initialValues: rabbitMqDraft(prepared),
    validateInputOnBlur: true,
    validate: (values) => rabbitMqProblems(values),
  });
  const f = form.values;
  return {
    endpoints: <RabbitMqEndpoints form={form} />,
    nameHint: "Optional. Defaults to the first management URL's host.",
    nodeWord: 'node',
    identityInput: (path) => form.getInputProps(path),
    valid: Object.keys(rabbitMqProblems(f)).length === 0,
    signature: JSON.stringify(rabbitMqConnection(f)),
    request: () => ({ ...identityOf(f), system: 'rabbitmq', connection: rabbitMqConnection(f) }),
    onSubmit: (run) => form.onSubmit(run, focusFirstInvalid(form.getInputNode)),
    onChecking: () => undefined,
    afterCheck: () => null,
    setFieldError: (field, message) => {
      const target = field.startsWith('managementUrls')
        ? 'managementUrls'
        : field.startsWith('amqpEndpoints')
          ? 'amqpEndpoints'
          : null;
      if (!target) return false;
      form.setFieldError(target, message);
      return true;
    },
  };
}

/** A refusal in the check or the response that says the node's fields were not enough: the pair the form opens. */
const gapIn = (check: ConnectionCheck) =>
  check.access.some(
    (a) => (a.capability === 'messages' || a.capability === 'notifications') && a.status === 'UNAVAILABLE',
  );

function useArtemisRegistration(check: ConnectionCheck | null, prepared: RegisterSearch): RegistrationDriver {
  // A prepared value the operator cannot see is one they cannot check.
  const [advancedOpen, setAdvancedOpen] = useState(() => {
    const { coreUsername, pattern } = artemisDraft(prepared);
    return Boolean(coreUsername || pattern);
  });
  const [adoptChoice, setAdoptChoice] = useState<boolean | null>(null);
  const afterProbe = useSlot('cluster.registration.afterProbe');
  const form = useForm<ArtemisFields & IdentityValues>({
    initialValues: artemisDraft(prepared),
    validateInputOnBlur: true,
    validate: artemisProblems,
  });
  const f = form.values;

  // Open the advanced fields on their own once a check reveals they'd matter: the operator never has to know they
  // exist until the ledger says so. A refusal, not an unproven capability: at check time no write has been attempted,
  // so message I/O is legitimately UNKNOWN and opening them for it would fire on every single registration.
  useEffect(() => {
    if (check && gapIn(check)) setAdvancedOpen(true);
  }, [check]);

  const adoptionOf = ({ check: result, passed }: { check: ConnectionCheck | null; passed: boolean }) =>
    passed ? (result?.adoption ?? null) : null;
  const adoptOf = (context: { check: ConnectionCheck | null; passed: boolean }) => {
    const adoption = adoptionOf(context);
    return adoption ? (adoptChoice ?? adoption.disagreements.length === 0) : false;
  };

  return {
    endpoints: <ArtemisEndpoints form={form} advancedOpen={advancedOpen} onAdvancedOpen={setAdvancedOpen} />,
    nameHint: "Optional. Defaults to the first broker's host.",
    nodeWord: 'broker',
    identityInput: (path) => form.getInputProps(path),
    valid: Object.keys(artemisProblems(f)).length === 0,
    // What the check's verdict depends on, credentials included: a check that stayed valid across a password edit
    // would vouch for credentials it never saw, which is the exact failure this gate exists to prevent.
    signature: JSON.stringify([
      seedsOf(f).urls,
      patternOf(f),
      f.username,
      f.password,
      f.coreUsername,
      f.corePassword,
      f.tlsBundle,
    ]),
    request: (context) => ({
      ...identityOf(f),
      system: 'artemis',
      adopt: adoptOf(context),
      connection: artemisConnection(f),
    }),
    onSubmit: (run) =>
      form.onSubmit(run, (errors) => {
        if (errors.pattern) flushSync(() => setAdvancedOpen(true));
        focusFirstInvalid(form.getInputNode)(errors);
      }),
    onChecking: () => setAdoptChoice(null),
    afterCheck: (context) => {
      const adoption = adoptionOf(context);
      return (
        <>
          {adoption ? <AdoptionChoice adoption={adoption} adopt={adoptOf(context)} onChange={setAdoptChoice} /> : null}
          {/* What the enabled features make of the check, such as the configuration it recommends; each reads its own
              part of the check's contributions. */}
          {context.check
            ? afterProbe.map(({ id, Component }) => (
                <Component key={id} contributions={context.check?.contributions ?? {}} />
              ))
            : null}
        </>
      );
    },
    setFieldError: (field, message) => {
      const path = artemisFieldPath(field);
      if (!path) return false;
      const boxes = f.moreSeeds.length;
      const index = /^moreSeeds\.(\d+)\.url$/.exec(path);
      form.setFieldError(index && Number(index[1]) >= boxes ? 'seed' : path, message);
      if (path === 'pattern') setAdvancedOpen(true);
      return true;
    },
  };
}

function useActiveMqRegistration(_: ConnectionCheck | null, prepared: RegisterSearch): RegistrationDriver {
  const form = useForm<ActiveMqFields & IdentityValues>({
    initialValues: activeMqDraft(prepared),
    validateInputOnBlur: true,
    validate: (values) => activeMqProblems(values),
  });
  const f = form.values;
  return {
    endpoints: <ActiveMqEndpoints form={form} />,
    nameHint: "Optional. Defaults to the first node's host.",
    nodeWord: 'node',
    identityInput: (path) => form.getInputProps(path),
    valid: Object.keys(activeMqProblems(f)).length === 0,
    signature: JSON.stringify(activeMqConnection(f)),
    request: () => ({ ...identityOf(f), system: 'activemq', connection: activeMqConnection(f) }),
    onSubmit: (run) => form.onSubmit(run, focusFirstInvalid(form.getInputNode)),
    onChecking: () => undefined,
    afterCheck: () => null,
    setFieldError: (field, message) => {
      const path = activeMqFieldPath(field);
      const index = Number(/\d+/.exec(path ?? '')?.[0]);
      if (!path || Number.isNaN(index) || index >= f.nodes.length) return false;
      form.setFieldError(path, message);
      return true;
    },
  };
}

/** The registration hook of each system Rahdar can register, by system id: the one place a system's form is chosen. */
export const REGISTRATIONS: Record<string, UseRegistration> = {
  artemis: useArtemisRegistration,
  kafka: useKafkaRegistration,
  rabbitmq: useRabbitMqRegistration,
  activemq: useActiveMqRegistration,
};
