import type { ReactNode } from 'react';
import { Box } from '@mantine/core';

import { useCan } from '../../kernel/auth/useCan.ts';
import { Notice } from '../../ui/Notice.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';

/**
 * A connection form for someone who may change it, and the same form read-only, with the reason, for someone who may not:
 * every field and button inside is off, so a reader never meets a control that the server would refuse.
 */
export function ConnectionWriteGate({ clusterId, children }: Readonly<{ clusterId: string; children: ReactNode }>) {
  const { can, loading } = useCan();
  const gate = permissionGate(can('cluster:write', clusterId), 'Change the connection', { loading });
  const readOnly = gate.kind === 'blocked';
  return (
    <>
      <Box component="fieldset" disabled={readOnly} bd={0} p={0} m={0} miw={0}>
        {children}
      </Box>
      {gate.kind === 'blocked' ? (
        // Below the form, where it appears without moving what was already drawn.
        <Notice tone="info" title="Read-only">
          {gate.reason}
        </Notice>
      ) : null}
    </>
  );
}
