import { useState } from 'react';
import { Combobox, TextInput, useCombobox } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';

import { refOf } from '../../../kernel/api/resourceId.ts';
import { MiddleTruncate } from '../../../ui/table/index.ts';
import { useClusters } from '../../clusters/index.ts';
import { MIN_QUERY, useApplicationMatches, useResourceMatches } from './api.ts';
import classes from './Dependencies.module.css';
import { flowName, NAMED_BY_WORD } from './names.ts';
import type { DependencySearch } from './search.ts';

type Start = Pick<DependencySearch, 'type' | 'cluster' | 'name' | 'by'>;

interface Option {
  value: string;
  label: string;
  hint: string;
  start: Start;
}

function useOptions(q: string) {
  const applications = useApplicationMatches(q);
  const resources = useResourceMatches(q);
  const clusters = useClusters();
  const wanted = q.toLowerCase();
  const long = q.length >= MIN_QUERY;
  const option = (start: Start, label: string, hint: string): Option => ({
    value: JSON.stringify([start.type, start.cluster, start.name, start.by]),
    label,
    hint,
    start,
  });
  const groups = [
    {
      label: 'Applications',
      options: (long ? (applications.data?.items ?? []) : []).map((a) =>
        option(
          { type: 'APPLICATION', cluster: a.clusterId ?? undefined, name: a.name, by: a.namedBy },
          a.name,
          [...(a.namedBy === 'CLIENT_ID' ? [] : [NAMED_BY_WORD[a.namedBy]]), a.clusters.join(', ')].join(' · '),
        ),
      ),
    },
    {
      label: 'Topics, queues and groups',
      options: (long ? (resources.data?.items.data ?? []) : []).map((r) =>
        option(
          { type: r.type, cluster: r.cluster.id, name: flowName(refOf(r.id)) },
          r.name,
          [
            r.kindLabel,
            r.cluster.name,
            ...(r.destination && r.destination !== r.name ? [`on ${r.destination}`] : []),
            ...(r.namespace ? [`in ${r.namespace}`] : []),
          ].join(' · '),
        ),
      ),
    },
    {
      label: 'Clusters',
      options: (clusters.data ?? [])
        .filter((c) => c.name.toLowerCase().includes(wanted))
        .slice(0, 8)
        .map((c) => option({ type: 'CLUSTER', cluster: c.id }, c.name, 'cluster')),
    },
  ].filter((g) => g.options.length > 0);
  return {
    groups,
    loading: long && (applications.isPending || resources.isPending),
    failed: applications.isError || resources.isError,
    more: Boolean(applications.data?.cut) || Boolean(resources.data?.items.hasNext),
  };
}

/** Finds what a question starts from, by a part of its name, on every cluster the viewer may read. */
export function StartPicker({ onPick }: Readonly<{ onPick: (start: Start) => void }>) {
  const [text, setText] = useState('');
  const [q] = useDebouncedValue(text.trim(), 250);
  const { groups, loading, failed, more } = useOptions(q);
  const store = useCombobox({ onDropdownClose: () => store.resetSelectedOption() });
  const waiting = loading || q !== text.trim();
  const all = groups.flatMap((g) => g.options);

  let note: string | null = null;
  if (waiting) note = 'Searching';
  else if (failed) note = 'Part of the search failed. Type again to retry.';
  else if (q.length < MIN_QUERY) note = `Type ${MIN_QUERY} characters to find applications, topics and queues.`;
  else if (all.length === 0) note = `Nothing you may read is named like "${q}".`;
  else if (more) note = 'More match. Type more of the name.';

  return (
    <Combobox
      store={store}
      withinPortal
      position="bottom-start"
      width="target"
      transitionProps={{ duration: 0 }}
      onOptionSubmit={(value) => {
        const chosen = all.find((o) => o.value === value);
        if (!chosen) return;
        setText('');
        store.closeDropdown();
        onPick(chosen.start);
      }}
    >
      <Combobox.Target>
        <TextInput
          label="Start from"
          placeholder="Application, topic, queue or cluster"
          size="xs"
          w="22rem"
          autoComplete="off"
          spellCheck={false}
          value={text}
          onChange={(e) => {
            setText(e.currentTarget.value);
            store.openDropdown();
            store.resetSelectedOption();
          }}
          onClick={() => store.openDropdown()}
          onFocus={() => store.openDropdown()}
          onBlur={() => store.closeDropdown()}
        />
      </Combobox.Target>
      <Combobox.Dropdown>
        <Combobox.Options aria-label="Places to start from" tabIndex={0} mah="22rem" style={{ overflowY: 'auto' }}>
          {groups.map((g) => (
            <Combobox.Group key={g.label} label={g.label}>
              {g.options.map((o) => (
                <Combobox.Option key={o.value} value={o.value}>
                  <span className={classes.option}>
                    <MiddleTruncate text={o.label} />
                    <small>{o.hint}</small>
                  </span>
                </Combobox.Option>
              ))}
            </Combobox.Group>
          ))}
        </Combobox.Options>
        {note ? <Combobox.Footer aria-live="polite">{note}</Combobox.Footer> : null}
      </Combobox.Dropdown>
    </Combobox>
  );
}
