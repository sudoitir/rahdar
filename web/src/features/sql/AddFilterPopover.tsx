import { useState } from 'react';
import { Autocomplete, Button, Popover, Select } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';
import { useForm } from '@mantine/form';
import { IconPlus } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import { focusFirstInvalid } from '../../ui/formErrors.ts';

import { useSearchCatalogue, useSearchFields, type SearchFieldsRequest, type SearchPlan } from './api.ts';
import { fieldKind, FIELD_HINTS, filterPredicate, NEEDS_VALUE, type Operator, type Values } from './filterPredicate.ts';
import { writeAppend } from './scopeWrite.ts';
import classes from './AddFilterPopover.module.css';

const OPERATORS: { value: Operator; label: string }[] = [
  { value: 'eq', label: '=' },
  { value: 'ne', label: '≠' },
  { value: 'gt', label: '>' },
  { value: 'lt', label: '<' },
  { value: 'contains', label: 'contains' },
  { value: 'empty', label: 'is empty' },
  { value: 'set', label: 'is set' },
  { value: 'between', label: 'between' },
];

/**
 * "+ Add filter" at the end of the scope bar (design 2.8): a field, an operator and a value in one popover, then
 * the predicate is appended to the query as one more AND term. It never reads the query back into the form.
 */
export function AddFilterPopover({
  plan,
  query,
  onQueryChange,
}: Readonly<{ plan: SearchPlan; query: string; onQueryChange: (next: string) => void }>) {
  const [opened, setOpened] = useState(false);
  const [broken, setBroken] = useState(false);
  const form = useForm<Values>({
    initialValues: { field: '', operator: 'eq', value: '', upper: '' },
    validateInputOnBlur: true,
    validate: {
      field: (v) => (v.trim() ? null : 'Choose a field to filter on.'),
      value: (v, all) => (NEEDS_VALUE.has(all.operator) && !v.trim() ? 'Enter the value to compare with.' : null),
      upper: (v, all) => (all.operator === 'between' && !v.trim() ? 'Enter the end of the range.' : null),
    },
  });

  const catalogue = useSearchCatalogue();
  const columns = Object.fromEntries((catalogue.data?.columns ?? []).map((c) => [c.name, c.type]));
  const names = Object.keys(columns);

  const source = plan.clauses
    ? query.slice(plan.clauses.from.from, plan.clauses.from.to).replace(/^\s*from\s+/i, '')
    : '*';
  const clusterIds = plan.scope.searched.length > 0 ? plan.scope.searched.map((c) => c.id) : null;
  const [typedField] = useDebouncedValue(form.values.field, 150);
  const [typedValue] = useDebouncedValue(form.values.value, 150);
  const dynamic = fieldKind(typedField);
  const fieldRequest: SearchFieldsRequest | null = dynamic
    ? { from: source || '*', clusterIds, kind: dynamic.kind, field: null, prefix: dynamic.prefix }
    : null;
  const fieldNames = useSearchFields(
    fieldRequest ?? { from: '*', clusterIds: null, kind: 'PROPERTY', field: null, prefix: '' },
    opened && fieldRequest !== null,
  );
  const valueRequest: SearchFieldsRequest = {
    from: source || '*',
    clusterIds,
    kind: 'VALUE',
    field: typedField.trim() || null,
    prefix: typedValue,
  };
  const wantsValue = NEEDS_VALUE.has(form.values.operator) && typedField.trim() !== '';
  const valueNames = useSearchFields(valueRequest, opened && wantsValue);

  const fieldData = dynamic
    ? (fieldNames.data?.items ?? []).map((i) => {
        const head = typedField.slice(0, typedField.length - dynamic.prefix.length);
        return `${head}${i.label}`;
      })
    : [...names, ...FIELD_HINTS];
  const valueData = (valueNames.data?.items ?? []).map((i) => i.label);

  const submit = form.onSubmit((values) => {
    const next = writeAppend(query, plan, filterPredicate(values, columns));
    setBroken(next === null);
    if (next === null) return;
    onQueryChange(next);
    form.reset();
    setOpened(false);
  }, focusFirstInvalid(form.getInputNode));

  return (
    <Popover opened={opened} onChange={setOpened} position="bottom-start" trapFocus returnFocus>
      <Popover.Target>
        <Button
          variant="subtle"
          size="sm"
          leftSection={<IconPlus size={ICON.sm} aria-hidden="true" />}
          aria-haspopup="dialog"
          aria-expanded={opened}
          onClick={() => setOpened((o) => !o)}
        >
          Add filter
        </Button>
      </Popover.Target>
      <Popover.Dropdown aria-label="Add a filter">
        <form noValidate onSubmit={submit} className={classes.form}>
          <Autocomplete
            label="Field"
            placeholder="status, props.orderId, headers.type"
            data={fieldData}
            // Tall enough for the five it lists, so the dropdown is not a scroll region with nothing focusable in it.
            maxDropdownHeight={200}
            // Inside the popover's own frame: the list drops over the fields below it, not out of the frame as a second layer.
            comboboxProps={{ withinPortal: false, shadow: 'none' }}
            limit={5}
            data-autofocus
            required
            {...form.getInputProps('field')}
          />
          <Select label="Operator" allowDeselect={false} data={OPERATORS} {...form.getInputProps('operator')} />
          {NEEDS_VALUE.has(form.values.operator) ? (
            <Autocomplete
              label={form.values.operator === 'between' ? 'From' : 'Value'}
              data={valueData}
              {...form.getInputProps('value')}
            />
          ) : null}
          {form.values.operator === 'between' ? (
            <Autocomplete label="To" data={valueData} {...form.getInputProps('upper')} />
          ) : null}
          {valueNames.data && wantsValue ? (
            <p className={classes.note}>From a few sampled messages; masked where policy masks.</p>
          ) : null}
          {broken ? (
            <p role="alert" className={classes.note}>
              Fix the error in the query before adding a filter.
            </p>
          ) : null}
          <div className={classes.actions}>
            <Button variant="default" size="compact-sm" onClick={() => setOpened(false)}>
              Cancel
            </Button>
            <Button type="submit" size="compact-sm">
              Add
            </Button>
          </div>
        </form>
      </Popover.Dropdown>
    </Popover>
  );
}
