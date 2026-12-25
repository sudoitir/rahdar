import { useState } from 'react';
import { Button, Text } from '@mantine/core';
import { useNavigate } from '@tanstack/react-router';

import { useCan } from '../../../kernel/auth/useCan.ts';
import { ApiError } from '../../../kernel/api/request.ts';
import { Notice } from '../../../ui/Notice.tsx';
import { notify, type ActionVerb } from '../../../ui/notify.ts';
import { PermissionGate } from '../../../ui/PermissionGate.tsx';
import { alreadyRegistered, useCheckConnection, useRegisterCluster, type LoadedSystem } from '../api.ts';
import { ClusterIdentityFields } from '../ClusterIdentityFields.tsx';
import classes from '../Clusters.module.css';
import { checkPassed, twoServing, unreachedNodes } from '../connectionCheck.ts';
import { ConnectionCheckPanel } from '../ConnectionCheckPanel.tsx';
import { RegistrationFailure } from '../RegistrationFailure.tsx';
import { isPrepared, preparedHosts, type RegisterSearch } from './draft.ts';
import { FeaturePreview } from './FeaturePreview.tsx';
import { REGISTRATIONS } from './systems.tsx';
import type { UseRegistration } from './types.ts';

const REGISTER: ActionVerb = { verb: 'Register', past: 'Registered', progressive: 'Registering' };

/** The refusal of an address by the endpoint policy (ADR-0262), which names the field it refused. */
function endpointRefusal(error: unknown): { field: string; message: string } | null {
  if (!(error instanceof ApiError) || !error.type.endsWith('/endpoint-refused')) return null;
  const { field } = error.problem;
  return typeof field === 'string' ? { field, message: error.message } : null;
}

function RegistrationFlow({
  useRegistration,
  prepared,
}: Readonly<{ useRegistration: UseRegistration; prepared: RegisterSearch }>) {
  const [checkedInputs, setCheckedInputs] = useState<string | null>(null);
  // The refusal that is shown on its own field, so it is not said a second time below the form.
  const [onField, setOnField] = useState<unknown>(null);
  const check = useCheckConnection();
  const register = useRegisterCluster();
  const navigate = useNavigate();
  const { can, loading } = useCan();
  const driver = useRegistration(check.data ?? null, prepared);

  const denied = !loading && !can('cluster:write');
  const result = check.data ?? null;
  const checkedThis = checkedInputs === driver.signature;
  const passed = checkedThis && result !== null && checkPassed(result);
  const context = { check: result, passed };
  const degraded = passed && result ? unreachedNodes(result) : [];
  // Brokers a registered cluster holds stay refused whichever call found it: the check, or a registration that lost a
  // race with another one. Only a new check of changed details can clear it.
  const registeredAlready =
    checkedThis &&
    Boolean(result?.alreadyRegistered ?? alreadyRegistered(check.error) ?? alreadyRegistered(register.error));

  function blockedReason(): string | null {
    if (!driver.valid) return 'Fill in the empty or invalid fields above, then check the connection.';
    if (check.isPending) return 'Checking the connection…';
    if (registeredAlready) return 'These brokers are registered already, so there is nothing to register.';
    if (passed) return null;
    if (checkedThis && result && twoServing(result)) {
      return 'Two nodes both serve this store. Stop one of them, then check again.';
    }
    if (result && !checkedThis) return 'Check the connection again: the details changed since the last check.';
    if (check.isError || (result && checkedThis)) {
      return 'The check did not pass. Fix what it reports above, then check again.';
    }
    return 'Check the connection first.';
  }
  const reason = blockedReason();

  /** Puts a refused address on the field the server named, when the form shows it. */
  function showOnField(error: unknown) {
    const refusal = endpointRefusal(error);
    if (refusal && driver.setFieldError(refusal.field, refusal.message)) setOnField(error);
  }

  const checkConnection = driver.onSubmit(() => {
    setCheckedInputs(driver.signature);
    setOnField(null);
    driver.onChecking();
    register.reset();
    check.mutate(driver.request(context), { onError: showOnField });
  });

  const save = () =>
    register.mutate(driver.request(context), {
      onSuccess: (detail) => {
        notify.succeeded({ action: REGISTER, subject: `cluster ${detail.name}` });
        void navigate({ to: `/clusters/${detail.id}` });
      },
      onError: showOnField,
    });

  return (
    <div className={classes.register}>
      <form className={classes.form} noValidate onSubmit={checkConnection}>
        {isPrepared(prepared) ? (
          <Notice title="Filled in by a link" tone="warning">
            Check every host before you enter a password. It is sent there.
            <ul className={classes.linkHosts} aria-label="Hosts in the link">
              {preparedHosts(prepared).map((host) => (
                <li key={host}>{host}</li>
              ))}
            </ul>
          </Notice>
        ) : null}
        <ClusterIdentityFields input={driver.identityInput} nameHint={driver.nameHint} />
        {driver.endpoints}

        <div aria-live="polite" className={classes.form}>
          {check.isError && check.error !== onField ? <RegistrationFailure error={check.error} /> : null}
          {result ? <ConnectionCheckPanel check={result} /> : null}
          {result ? <FeaturePreview features={result.features} /> : null}
          {register.isError && register.error !== onField ? <RegistrationFailure error={register.error} /> : null}
        </div>

        {driver.afterCheck(context)}

        <div className={`${classes.actions} ${classes.stickyActions}`}>
          {reason && !denied ? (
            <Text size="xs" c="dimmed" className={classes.reason}>
              {reason}
            </Text>
          ) : null}
          {degraded.length > 0 ? (
            <Text size="xs" className={classes.reason}>
              {`${degraded.length} ${driver.nodeWord}${degraded.length === 1 ? ' was' : 's were'} not reached, so the cluster will be shown degraded.`}
            </Text>
          ) : null}
          <Button type="submit" variant="default" loading={check.isPending}>
            Check connection
          </Button>
          <PermissionGate
            what="registering a cluster"
            verdict={
              denied
                ? { kind: 'blocked', reason: 'Registering a cluster needs the cluster:write permission on Rahdar.' }
                : { kind: 'allowed', uncertain: false }
            }
          >
            <Button
              loading={register.isPending}
              disabled={denied || !driver.valid || !passed || registeredAlready}
              onClick={save}
            >
              Register cluster
            </Button>
          </PermissionGate>
        </div>
      </form>
    </div>
  );
}

/**
 * The one add-a-cluster form, for every system Rahdar loads: who the cluster is, the system's endpoints, credentials
 * and TLS, the connection check with each node's reach and role, what the cluster will and will not offer, and
 * Register. Register waits for a passing check of exactly these inputs, and shows its reason while it waits; for
 * someone without `cluster:write` it stays visible and disabled, with the reason beside it.
 */
export function RegisterClusterForm({
  system,
  prepared = {},
}: Readonly<{ system: LoadedSystem; prepared?: RegisterSearch }>) {
  const useRegistration = REGISTRATIONS[system.id];
  if (!useRegistration) {
    return (
      <Notice title="This system cannot be registered here" tone="warning">
        {`Rahdar has no registration form for ${system.name}.`}
      </Notice>
    );
  }
  return <RegistrationFlow key={system.id} useRegistration={useRegistration} prepared={prepared} />;
}
