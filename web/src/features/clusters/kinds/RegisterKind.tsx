import { useNavigate } from '@tanstack/react-router';

import { useCan } from '../../../kernel/auth/useCan.ts';
import { notify, type ActionVerb } from '../../../ui/notify.ts';
import classes from '../Clusters.module.css';
import { useCheckRegistration, useRegisterPluginCluster, type PluginClusterKind } from './api.ts';
import { KindConnectionForm } from './KindConnectionForm.tsx';
import { NOTHING_STORED, valuesOf } from './kindForm.ts';

const REGISTER: ActionVerb = { verb: 'Register', past: 'Registered', progressive: 'Registering' };

/** Registering a cluster whose kind a plugin adds, with the fields the plugin declares. */
export function RegisterKind({ kind }: Readonly<{ kind: PluginClusterKind }>) {
  const check = useCheckRegistration();
  const register = useRegisterPluginCluster();
  const navigate = useNavigate();
  const { can, loading } = useCan();
  const denied = !loading && !can('cluster:write');
  return (
    <div className={classes.register}>
      <KindConnectionForm
        kind={kind}
        initial={valuesOf(kind)}
        stored={NOTHING_STORED}
        bodyOf={(values, connection) => ({
          kind: kind.kind,
          name: values.name.trim(),
          description: values.description.trim() || undefined,
          environmentId: values.environmentId || undefined,
          ...connection,
          certificate: connection?.certificate || undefined,
        })}
        check={check}
        save={register}
        saveLabel="Register cluster"
        gate={{
          what: 'registering a cluster',
          verdict: denied
            ? { kind: 'blocked', reason: 'Registering a cluster needs the cluster:write permission on Rahdar.' }
            : { kind: 'allowed', uncertain: false },
        }}
        onSaved={(detail) => {
          notify.succeeded({ action: REGISTER, subject: `cluster ${detail.summary.name}` });
          void navigate({ to: `/clusters/${detail.summary.id}` });
        }}
      />
    </div>
  );
}
