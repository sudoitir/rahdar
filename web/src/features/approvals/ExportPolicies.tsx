import { Button } from '@mantine/core';

import { download } from '../../ui/download.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { useExportPolicies } from './api.ts';
import { exportName } from './transfer.ts';

const EXPORT: ActionVerb = { verb: 'Export', past: 'Exported', progressive: 'Exporting' };

/** Saves every policy, with its history, as a file that the import reads. */
export function ExportPolicies() {
  const file = useExportPolicies();
  const run = () =>
    file.mutate(undefined, {
      onSuccess: (policies) => {
        download(exportName(new Date()), `${JSON.stringify(policies, null, 2)}\n`, 'application/json');
        // It leaves them out for somebody who may not see the channels, and nothing else would say so.
        const routes = policies.notificationRoutes ? '' : ', without what channels are told';
        notify.succeeded({ action: EXPORT, subject: `the policies${routes}` });
      },
      onError: (error) =>
        notify.settle(error, { action: EXPORT, subject: 'the policies', cause: error.message, next: 'Try again.' }),
    });
  return (
    <Button variant="default" size="xs" loading={file.isPending} onClick={run}>
      Export
    </Button>
  );
}
