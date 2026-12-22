import { IconDownload } from '@tabler/icons-react';

import { useActionHost } from '../../kernel/actions/hostContext.ts';
import { ActionMenuItem } from '../../ui/ActionMenuItem.tsx';
import type { GateVerdict } from '../../ui/permissionGate.ts';
import { download } from '../../ui/download.ts';
import { MenuSection } from './ActionsMenu.tsx';
import { exportName, toCsv, toJson, type ExportRecord } from './exportPage.ts';
import { formatNumber } from '../../ui/number.ts';

const NONE: GateVerdict = { kind: 'blocked', reason: 'No records are shown to export.' };

/** Exports the records in view as CSV or JSON, and says what the file holds. With none the items stay and say why. */
export function ExportItems({ records, topic }: Readonly<{ records: ExportRecord[]; topic: string }>) {
  const host = useActionHost();
  const count = records.length;
  const formats = [
    { name: 'CSV', extension: 'csv', type: 'text/csv;charset=utf-8', write: toCsv },
    { name: 'JSON', extension: 'json', type: 'application/json;charset=utf-8', write: toJson },
  ] as const;
  return (
    <MenuSection
      label="Export"
      note={
        count === 0
          ? undefined
          : `The ${formatNumber(count)} ${count === 1 ? 'record' : 'records'} shown. Masked values stay masked in the file.`
      }
    >
      {formats.map(({ name, extension, type, write }) => (
        <ActionMenuItem
          key={name}
          label={name}
          icon={<IconDownload size="1rem" aria-hidden />}
          verdict={count === 0 ? NONE : undefined}
          onExplain={(verdict) => host.explain(verdict, `exporting ${name}`)}
          onSelect={() => download(exportName(topic, extension), write(records), type)}
        />
      ))}
    </MenuSection>
  );
}
