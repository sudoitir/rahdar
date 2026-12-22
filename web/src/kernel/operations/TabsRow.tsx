import type { ReactNode } from 'react';
import { Tabs } from '@mantine/core';

import { TableControlsHost } from '../../ui/table/TableControlsHost.tsx';
import classes from './TabsRow.module.css';

/**
 * A page's tabs, with the controls of the table right under them at the end of the same row, so its count and its
 * Columns control never take a row of their own. A panel that holds such a table is not kept mounted while hidden: its
 * controls would stand in the row too.
 */
export function TabsRow({ children }: Readonly<{ children: ReactNode }>) {
  return (
    <div className={classes.row} data-as-controls="row">
      <Tabs.List>{children}</Tabs.List>
      <TableControlsHost />
    </div>
  );
}
