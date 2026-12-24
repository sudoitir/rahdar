import type { ReactNode } from 'react';
import { Box } from '@mantine/core';

import { Notice } from '../../ui/Notice.tsx';

/** What a cluster that the server's clusters file declares shows in place of a change: the same content, off, and why. */
export function DeclaredGate({ declared, children }: Readonly<{ declared: boolean; children: ReactNode }>) {
  if (!declared) return <>{children}</>;
  return (
    <>
      <Notice tone="info" title="Declared in a file">
        Change this cluster in the server&apos;s clusters file.
      </Notice>
      <Box component="fieldset" disabled bd={0} p={0} m={0} miw={0}>
        {children}
      </Box>
    </>
  );
}
