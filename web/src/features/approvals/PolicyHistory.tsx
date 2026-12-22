import { Button, Group, Select, Text } from '@mantine/core';
import { useNavigate, useSearch } from '@tanstack/react-router';

import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { FieldRow } from '../../ui/FieldRow.tsx';
import { Section } from '../../ui/Section.tsx';
import { DataTable } from '../../ui/table/index.ts';
import type { Places, Policy } from './api.ts';
import classes from './Policies.module.css';
import { differenceColumns, versionColumns } from './columns.tsx';
import { differences, draftOf } from './policy.ts';

const nameOf = (version: Policy) => `Version ${version.version}${version.deleted ? ', deleted' : ''}`;

/** Two versions of a policy, field by field, whichever way round they were chosen. The two are in the address. */
function Compare({ versions, places }: Readonly<{ versions: Policy[]; places: Places }>) {
  const search = useSearch({ strict: false }) as { before?: number; after?: number };
  const navigate = useNavigate();
  const find = (number: number | undefined) => versions.find((version) => version.version === number);
  const after = find(search.after) ?? versions[0];
  const before = find(search.before) ?? versions.find((version) => version.version < after.version) ?? after;
  const choose = (next: { before?: number; after?: number }) =>
    void navigate({
      to: '.',
      search: { before: before.version, after: after.version, ...next },
      replace: true,
    } as never);
  const options = versions.map((version) => ({ value: String(version.version), label: nameOf(version) }));
  const rows = differences(draftOf(before), draftOf(after), places);
  const deletion = before.deleted !== after.deleted;

  return (
    <Section title="Compare two versions" headingLevel={3}>
      <div className={classes.versions}>
        <FieldRow>
          <Select
            label="From"
            allowDeselect={false}
            data={options}
            value={String(before.version)}
            onChange={(value) => value && choose({ before: Number(value) })}
          />
          <Select
            label="To"
            allowDeselect={false}
            data={options}
            value={String(after.version)}
            onChange={(value) => value && choose({ after: Number(value) })}
          />
        </FieldRow>
      </div>
      <Text size="sm" role="status">
        {rows.length === 0 && (deletion ? 'Only the deletion is between them.' : 'They say the same.')}
        {rows.length > 0 && (rows.length === 1 ? '1 field differs.' : `${rows.length} fields differ.`)}
      </Text>
      {rows.length > 0 ? (
        <DataTable
          variant="static"
          columnsMenu={false}
          label={`${nameOf(before)} and ${nameOf(after).toLowerCase()}`}
          columns={differenceColumns(nameOf(before), nameOf(after))}
          data={rows}
          rowKey={(row) => row.field}
          empty={null}
        />
      ) : null}
    </Section>
  );
}

/** Every version of a policy, newest first, with what each changed. A request keeps the version that held it. */
export function PolicyHistory({
  versions,
  places,
  more,
}: Readonly<{
  versions: Policy[];
  places: Places;
  /** Loads the older ones, when there are any. */
  more?: { load: () => void; loading: boolean };
}>) {
  useDisplayZone();
  const rows = versions.map((version, i) => ({
    version,
    previous: versions[i + 1] ?? (more ? undefined : null),
  }));
  return (
    <Section title="History" description="A request keeps the version that held it.">
      <DataTable
        variant="static"
        columnsMenu={false}
        label="Versions"
        columns={versionColumns(places)}
        data={rows}
        rowKey={(row) => String(row.version.version)}
        empty={null}
      />
      {more ? (
        <Group justify="center">
          <Button variant="default" size="xs" loading={more.loading} onClick={more.load}>
            Load older versions
          </Button>
        </Group>
      ) : null}
      {versions.length > 1 ? <Compare versions={versions} places={places} /> : null}
    </Section>
  );
}
