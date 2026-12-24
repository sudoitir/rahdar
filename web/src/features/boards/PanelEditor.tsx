import { useState } from 'react';
import {
  MultiSelect,
  NumberInput,
  SegmentedControl,
  Select,
  SimpleGrid,
  Stack,
  Switch,
  TextInput,
  Input,
} from '@mantine/core';
import { useDebouncedCallback } from '@mantine/hooks';

import { DetailHead } from '../../ui/DetailHead.tsx';
import { useClusters } from '../clusters/index.ts';
import { DEFAULT_TOP, isSplit, type Panel } from './api.ts';
import { BOARD_METRICS, metricOf, titleOf } from './metrics.ts';

const KINDS = [
  { value: 'CHART', label: 'Chart' },
  { value: 'FIGURE', label: 'Figure' },
  { value: 'TOP', label: 'Top list' },
  { value: 'ALERTS', label: 'Alerts' },
];
const WIDTHS = [
  { value: '1', label: '¼' },
  { value: '2', label: '½' },
  { value: '3', label: '¾' },
  { value: '4', label: 'Full' },
];

/** Text that is asked for once the typing rests. */
function Typed({
  label,
  placeholder,
  value,
  onChange,
}: Readonly<{ label: string; placeholder?: string; value: string; onChange: (next: string | null) => void }>) {
  const [text, setText] = useState(value);
  const send = useDebouncedCallback((next: string) => onChange(next.trim() || null), {
    delay: 400,
    flushOnUnmount: true,
  });
  return (
    <TextInput
      label={label}
      placeholder={placeholder}
      maxLength={200}
      value={text}
      onChange={(event) => {
        setText(event.currentTarget.value);
        send(event.currentTarget.value);
      }}
      // What is typed is on the board before the button that takes the focus is pressed.
      onBlur={() => send.flush()}
    />
  );
}

/** A limit as it is typed: "1." is on its way to a number, and is not wiped for being none yet. */
function Limit({
  label,
  value,
  onChange,
}: Readonly<{ label: string; value: number | null | undefined; onChange: (next: number | null) => void }>) {
  const [text, setText] = useState<string | number>(value ?? '');
  return (
    <NumberInput
      label={label}
      hideControls
      min={0}
      thousandSeparator=","
      value={text}
      onChange={(next) => {
        setText(next);
        const number = Number(next);
        onChange(next === '' || !Number.isFinite(number) ? null : number);
      }}
    />
  );
}

/** What the open panel asks for and how it is drawn. Every change is on the board at once. */
export function PanelEditor({
  panel,
  onChange,
  onClose,
}: Readonly<{ panel: Panel; onChange: (next: Panel) => void; onClose: () => void }>) {
  const clusters = useClusters().data ?? [];
  const set = (change: Partial<Panel>) => onChange({ ...panel, ...change });
  const { fewerIsWorse, label } = metricOf(panel.metric);
  const measures = panel.kind !== 'ALERTS';
  const choose = (kind: Panel['kind']) =>
    set({
      kind,
      metric: kind === 'ALERTS' ? null : (panel.metric ?? BOARD_METRICS[0].id),
      splitBy: kind === 'TOP' && panel.splitBy !== 'CLUSTER' ? 'SUBSCRIPTION' : (panel.splitBy ?? 'TOTAL'),
    });
  const many = panel.kind === 'TOP' || (panel.kind === 'CHART' && isSplit(panel));
  const limit = (at: 'warnAt' | 'criticalAt', words: string) => (
    <Limit
      label={`${words} at${fewerIsWorse ? ' or below' : ''}`}
      value={panel[at]}
      onChange={(value) => set({ [at]: value })}
    />
  );
  return (
    <>
      <DetailHead title={titleOf(panel)} closeLabel="Close the panel's settings" onClose={onClose} />
      <Stack gap="sm">
        <Input.Wrapper label="Show" labelElement="div">
          <SegmentedControl
            fullWidth
            aria-label="Show"
            data={KINDS}
            value={panel.kind}
            onChange={(kind) => choose(kind as Panel['kind'])}
          />
        </Input.Wrapper>
        {measures ? (
          <Select
            label="Metric"
            allowDeselect={false}
            data={BOARD_METRICS.map((m) => ({ value: m.id, label: m.label }))}
            value={panel.metric}
            onChange={(metric) => set({ metric })}
          />
        ) : null}
        <MultiSelect
          label="Clusters"
          placeholder={panel.clusters?.length ? undefined : 'All clusters'}
          searchable
          clearable
          data={clusters.map((c) => ({ value: c.id, label: c.name }))}
          value={panel.clusters ?? []}
          onChange={(next) => set({ clusters: next })}
        />
        {measures ? (
          <Typed
            key={panel.id}
            label="Subscriptions"
            placeholder="All, or part of a name, or orders.*"
            value={panel.name ?? ''}
            onChange={(name) => set({ name })}
          />
        ) : null}
        {panel.kind === 'CHART' || panel.kind === 'TOP' ? (
          <Select
            label={panel.kind === 'TOP' ? 'A row for each' : 'A line for each'}
            allowDeselect={false}
            data={[
              ...(panel.kind === 'CHART' ? [{ value: 'TOTAL', label: 'Nothing, one total' }] : []),
              { value: 'CLUSTER', label: 'Cluster' },
              { value: 'SUBSCRIPTION', label: 'Subscription' },
            ]}
            value={panel.splitBy ?? 'TOTAL'}
            onChange={(splitBy) => set({ splitBy: splitBy as Panel['splitBy'] })}
          />
        ) : null}
        {many ? (
          <NumberInput
            label="At most"
            min={1}
            max={20}
            clampBehavior="strict"
            value={panel.top ?? DEFAULT_TOP}
            onChange={(top) => set({ top: typeof top === 'number' && top >= 1 ? top : null })}
          />
        ) : null}
        {panel.kind === 'FIGURE' || (panel.kind === 'CHART' && !many) ? (
          <Switch
            mb="sm"
            label="Compare with the time before"
            checked={panel.compare ?? false}
            onChange={(event) => set({ compare: event.currentTarget.checked })}
          />
        ) : null}
        {measures ? (
          <SimpleGrid cols={2} spacing="sm">
            {limit('warnAt', 'Warning')}
            {limit('criticalAt', 'Critical')}
          </SimpleGrid>
        ) : null}
        <Typed
          key={`${panel.id}-title`}
          label="Title"
          placeholder={panel.title ? undefined : titleOf({ ...panel, title: null }) || label}
          value={panel.title ?? ''}
          onChange={(title) => set({ title })}
        />
        <Input.Wrapper label="Width" labelElement="div">
          <SegmentedControl
            fullWidth
            aria-label="Width"
            data={WIDTHS}
            value={String(panel.width)}
            onChange={(width) => set({ width: Number(width) })}
          />
        </Input.Wrapper>
      </Stack>
    </>
  );
}
