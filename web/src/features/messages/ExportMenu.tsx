import { Button, Menu } from '@mantine/core';
import { IconDownload } from '@tabler/icons-react';

import { download } from '../../ui/download.ts';
import { ICON } from '../../ui/icons.ts';
import { exportName, toCsv, toJson, type ExportRecord } from './exportPage.ts';

/** Export the records in view as CSV or JSON, and say what the file holds. The menu stays enabled so its reason can be read. */
export function ExportMenu({ records, topic }: Readonly<{ records: ExportRecord[]; topic: string }>) {
  const none = records.length === 0;
  const shown = `${records.length.toLocaleString('en-US')} record${records.length === 1 ? '' : 's'}`;
  return (
    <Menu position="bottom-end" withinPortal>
      <Menu.Target>
        <Button size="xs" variant="default" leftSection={<IconDownload size={ICON.sm} aria-hidden />}>
          Export
        </Button>
      </Menu.Target>
      <Menu.Dropdown>
        <Menu.Label>
          {none ? 'No records are shown to export.' : `Writes the ${shown} shown.`} Masked values stay masked in the
          file.
        </Menu.Label>
        <Menu.Item
          disabled={none}
          onClick={() => download(exportName(topic, 'csv'), toCsv(records), 'text/csv;charset=utf-8')}
        >
          CSV
        </Menu.Item>
        <Menu.Item
          disabled={none}
          onClick={() => download(exportName(topic, 'json'), toJson(records), 'application/json;charset=utf-8')}
        >
          JSON
        </Menu.Item>
      </Menu.Dropdown>
    </Menu>
  );
}
