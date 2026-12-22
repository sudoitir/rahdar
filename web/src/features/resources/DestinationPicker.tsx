import type React from 'react';
import { useLayoutEffect, useMemo, useRef, useState } from 'react';
import { Button, Chip, Combobox, Group, Text, TextInput, Tooltip, useCombobox } from '@mantine/core';
import { useDebouncedValue } from '@mantine/hooks';

import styles from './DestinationPicker.module.css';

import {
  destinationLabelOf,
  destinationOf,
  routingTypeOf,
  useDestinationOptions,
  useSubscriptions,
  type SubscriptionView,
} from './api.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { backlogPhrase } from '../../ui/backlog.ts';
import { useTruncated } from '../../ui/useTruncated.ts';
import { formatNumber } from '../../ui/number.ts';

const SUGGESTION_LIMIT = 300;
const ROUTING_TYPES = ['ANYCAST', 'MULTICAST'] as const;
type RoutingType = (typeof ROUTING_TYPES)[number];

/** What the picker offers: a destination by its name (a request-reply setup), or a subscription by its own (a move). */
export type PickKind = 'destination' | 'subscription';

export interface DestinationPickerProps {
  clusterId: string;
  value: string;
  onChange: (value: string) => void;
  /**
   * `destination` (the default) offers one option per destination, valued by its name. `subscription` offers one per
   * subscription, valued and labelled by its own name, so a queue whose address has another name is never lost.
   */
  pick?: PickKind;
  /**
   * Reports the row a choice came from, or `null` when the text was typed by hand, so a caller can send the row's id
   * instead of building one from a name.
   */
  onPick?: (row: SubscriptionView | null) => void;
  label?: string;
  description?: string;
  placeholder?: string;
  /**
   * Offer only what the caller holds this permission on (such as `message:send`), and say so when a typed name is one
   * they do not hold it on. A name that is not on the broker yet is left to the server.
   */
  permission?: string;
  /** Shown under the field when what was typed matches nothing on the broker. */
  unknownHint?: string;
  /**
   * A subscription not to offer, by its id: the source of a move, which cannot be its own target. A name typed by hand
   * is still the caller's to check.
   */
  exclude?: string;
  w?: number | string;
  disabled?: boolean;
  /** So a form can move focus here when this is the first invalid field. */
  inputRef?: React.Ref<HTMLInputElement>;
  error?: React.ReactNode;
  onBlur?: () => void;
  onFocus?: () => void;
  /** Set by `form.getInputProps`, so `form.getInputNode` finds the input. */
  'data-path'?: string;
}

/** One option: what is shown, what is submitted, and the row it came from. */
interface Entry {
  key: string;
  label: string;
  row: SubscriptionView;
}

/** The name on the first line, cut with an ellipsis; the full name is a tooltip after a pause, only when it is cut. */
function OptionName({ text }: Readonly<{ text: string }>) {
  const { ref, truncated } = useTruncated<HTMLSpanElement>(text);
  return (
    <Tooltip label={text} openDelay={500} disabled={!truncated} withinPortal>
      <span ref={ref} className={styles.name}>
        {text}
      </span>
    </Tooltip>
  );
}

/** The parts of an option's second line, and the words a screen reader hears for the whole option. */
function partsOf(entry: Entry, pick: PickKind) {
  const { row } = entry;
  const destination =
    pick === 'subscription' && destinationOf(row) && destinationOf(row) !== entry.label ? destinationOf(row) : '';
  const routing = routingTypeOf(row).toLowerCase();
  const nodes = row.clusterWide ? '' : `on ${row.nodesPresent} of ${row.nodesTotal} nodes`;
  return {
    destination,
    routing,
    nodes,
    spoken: [entry.label, destination, routing, backlogPhrase(row.backlog, 'messages'), nodes]
      .filter(Boolean)
      .join(', '),
  };
}

/**
 * Pick a destination or a subscription by name, with the broker's own list to choose from.
 *
 * Free text is deliberately allowed: an operator may be naming one that does not exist yet, or one that only appears
 * under load. So this suggests, it never constrains, but it says so when what you typed matches nothing, because a
 * silent typo is the failure this component exists to prevent.
 *
 * Suggestions come from subscriptions because a subscription carries the routing type and the depth. Search runs on
 * the server (`q`), so the list stays bounded on a broker with thousands of subscriptions. The dropdown is in a
 * portal, above its dialog, so a dialog never scrolls or clips because of it.
 */
export function DestinationPicker({
  clusterId,
  value,
  onChange,
  pick = 'destination',
  onPick,
  label,
  description,
  placeholder,
  permission,
  unknownHint,
  exclude,
  w,
  disabled,
  inputRef,
  error,
  onBlur,
  onFocus,
  'data-path': dataPath,
}: Readonly<DestinationPickerProps>) {
  const combobox = useCombobox({ onDropdownClose: () => combobox.resetSelectedOption() });
  const [types, setTypes] = useState<RoutingType[]>([]);
  const [debounced] = useDebouncedValue(value, 200);
  // The dropdown holds its own focusable controls, so closing on every blur
  // would put the routing-type filter out of reach of the keyboard entirely.
  const input = useRef<HTMLInputElement | null>(null);
  const dropdown = useRef<HTMLDivElement>(null);
  const noun = pick;
  // The hint about a name no subscription has is a validation message: it waits until the field has been left.
  const [left, setLeft] = useState(false);

  const subscriptions = useSubscriptions(clusterId, { q: debounced || undefined, size: SUGGESTION_LIMIT });

  // Sending is granted on a destination, so a target is held back by the permission the caller has on the destination
  // it is bound to. A subscription's own row never lists it. A subscription the text matched may be bound to a
  // destination the text does not name, so the subscription mode asks for the destinations unfiltered.
  const destinations = useDestinationOptions(
    clusterId,
    { q: pick === 'destination' ? debounced || undefined : undefined, size: SUGGESTION_LIMIT },
    Boolean(permission),
  );
  const rows = subscriptions.data?.data ?? [];
  // Until the answer arrives nothing is withheld: an answer not yet known is no refusal. A subscription with no
  // destination (an ActiveMQ Classic queue) is sent to directly; the server checks it, so it is offered.
  const barred = useMemo(() => {
    if (!permission || !destinations.data) return new Set<string>();
    const refused = new Set(
      destinations.data.data.filter((a) => !a.allowedActions.includes(permission)).map((a) => a.name),
    );
    if (pick === 'destination') return refused;
    return new Set((subscriptions.data?.data ?? []).filter((r) => refused.has(destinationOf(r))).map((r) => r.name));
  }, [destinations.data, subscriptions.data, permission, pick]);

  const labelOf = (row: SubscriptionView) => (pick === 'subscription' ? row.name : destinationLabelOf(row));
  const permitted = useMemo(
    () => (subscriptions.data?.data ?? []).filter((r) => r.id !== exclude && !barred.has(labelOf(r))),
    // oxlint-disable-next-line react-hooks/exhaustive-deps
    [subscriptions.data, barred, pick, exclude],
  );
  const options = useMemo<Entry[]>(() => {
    const wanted = types.length === 0 ? null : new Set<string>(types);
    const entries = new Map<string, Entry>();
    for (const row of permitted) {
      if (wanted && !wanted.has(routingTypeOf(row))) continue;
      // A destination is one thing to whoever picks it, wherever it is held: keep the busiest row and count the rest
      // as coverage. A subscription is its own row.
      const key = pick === 'subscription' ? row.id : destinationLabelOf(row);
      const seen = entries.get(key);
      if (!seen || (row.backlog.value ?? 0) > (seen.row.backlog.value ?? 0)) {
        entries.set(key, { key, label: labelOf(row), row });
      }
    }
    return [...entries.values()].sort((a, b) => a.label.localeCompare(b.label));
    // oxlint-disable-next-line react-hooks/exhaustive-deps
  }, [permitted, types, pick]);

  // The chips are offered only where a loaded row has a routing type: data decides, not the system.
  const hasRoutingTypes = rows.some((r) => routingTypeOf(r) !== '');

  const matchesKnown = options.some((o) => o.label === value);
  const unknown = left && Boolean(unknownHint) && value.trim() !== '' && !subscriptions.isFetching && !matchesKnown;
  const notAllowed =
    permission && barred.has(value) ? `You do not hold ${permission} on the ${noun} ${value}.` : undefined;

  const choose = (key: string) => {
    const entry = options.find((o) => o.key === key);
    if (!entry) return;
    onChange(entry.label);
    onPick?.(entry.row);
    combobox.closeDropdown();
  };

  const clearTypes = () => setTypes([]);
  const notice = (() => {
    if (subscriptions.isError) {
      return (
        <Combobox.Empty className={styles.notice}>
          Could not read this cluster&rsquo;s subscriptions: {subscriptions.error.message} You can still type{' '}
          {pick === 'subscription' ? 'a name' : 'an destination by hand'}.
        </Combobox.Empty>
      );
    }
    if (subscriptions.isPending) {
      return (
        <Combobox.Empty className={styles.notice}>
          <LoadingState
            variant="inline"
            label={`Loading ${pick === 'subscription' ? 'subscriptions' : 'destinations'}`}
          />{' '}
          Loading {pick === 'subscription' ? 'subscriptions' : 'destinations'}…
        </Combobox.Empty>
      );
    }
    if (options.length > 0) return null;
    if (pick === 'destination') {
      return (
        <Combobox.Empty className={styles.notice}>
          {types.length > 0
            ? 'No destination here matches that name and routing type. Clear the type filter, or type the name in full to use it anyway.'
            : 'No destination on this cluster matches that name. Type it in full to use it anyway — Rahdar will start tracing once it appears.'}
        </Combobox.Empty>
      );
    }
    if (rows.length === 0 && debounced.trim() === '') {
      return <Combobox.Empty className={styles.notice}>This cluster has no subscription yet.</Combobox.Empty>;
    }
    if (permitted.length === 0 && rows.length > 0 && permission) {
      return (
        <Combobox.Empty className={styles.notice}>
          None of the {formatNumber(rows.length)} subscriptions here lets you send: sending needs {permission} on the
          target.
        </Combobox.Empty>
      );
    }
    if (types.length > 0 && permitted.length > 0) {
      return (
        <Combobox.Empty className={styles.notice}>
          No subscription with routing type {types.map((t) => t.toLowerCase()).join(' or ')} matches.{' '}
          <Button variant="subtle" size="compact-xs" onClick={clearTypes}>
            Clear the routing type
          </Button>
        </Combobox.Empty>
      );
    }
    return (
      <Combobox.Empty className={styles.notice}>
        No subscription matches &ldquo;{value}&rdquo;. Type the full name to use it anyway.
      </Combobox.Empty>
    );
  })();

  const chipsId = `${label ?? noun}-type-filter`;
  const focusInput = () => input.current?.focus();
  const setInput = (node: HTMLInputElement | null) => {
    input.current = node;
    if (typeof inputRef === 'function') inputRef(node);
    else if (inputRef) inputRef.current = node;
  };
  const within = (target: EventTarget | null) => target instanceof Node && Boolean(dropdown.current?.contains(target));

  // The dropdown hangs under the field's message, not under the input: a message under an open dropdown was hidden
  // exactly when it mattered, while the operator was still choosing.
  const root = useRef<HTMLDivElement>(null);
  const message = error ?? notAllowed ?? (unknown ? unknownHint : undefined);
  const [offset, setOffset] = useState(4);
  useLayoutEffect(() => {
    const field = input.current?.getBoundingClientRect();
    const box = root.current?.getBoundingClientRect();
    setOffset(message && field && box ? Math.max(4, Math.round(box.bottom - field.bottom) + 2) : 4);
  }, [message]);

  return (
    <div className={styles.root} ref={root}>
      <Combobox
        store={combobox}
        withinPortal
        position="bottom-start"
        offset={offset}
        // It turns above the field when there is more room there, and never runs past the window: at 200% zoom it
        // held more options than the window, and the last ones could not be reached.
        middlewares={{
          flip: true,
          shift: true,
          size: {
            padding: 8,
            apply: ({ availableHeight, elements }) => {
              elements.floating.style.setProperty('--picker-room', `${Math.max(availableHeight, 96)}px`);
            },
          },
        }}
        width="target"
        transitionProps={{ duration: 0 }}
        onOptionSubmit={choose}
      >
        <Combobox.Target>
          <TextInput
            ref={setInput}
            data-path={dataPath}
            label={label}
            description={description}
            placeholder={placeholder}
            value={value}
            disabled={disabled}
            w={w}
            autoComplete="off"
            spellCheck={false}
            onChange={(e) => {
              onChange(e.currentTarget.value);
              onPick?.(null);
              combobox.openDropdown();
              combobox.updateSelectedOptionIndex();
            }}
            onClick={() => combobox.openDropdown()}
            onFocus={() => {
              combobox.openDropdown();
              onFocus?.();
            }}
            onKeyDown={(e) => {
              // Tab leads on to the routing types, which sit in the dropdown, outside the form's own tab order.
              if (e.key === 'Tab' && !e.shiftKey && hasRoutingTypes && combobox.dropdownOpened) {
                const first = dropdown.current?.querySelector<HTMLElement>('input[type="checkbox"]');
                if (first) {
                  e.preventDefault();
                  first.focus();
                }
              }
            }}
            onBlur={(e) => {
              // Keep the dropdown open while focus moves to the routing types inside it.
              if (within(e.relatedTarget)) return;
              combobox.closeDropdown();
              setLeft(true);
              onBlur?.();
            }}
            rightSection={
              subscriptions.isFetching ? (
                <LoadingState
                  variant="inline"
                  label={`Loading ${noun === 'subscription' ? 'subscriptions' : 'destinations'}`}
                />
              ) : (
                <Combobox.Chevron />
              )
            }
            rightSectionPointerEvents="none"
            error={message}
            classNames={{ error: styles.error }}
          />
        </Combobox.Target>

        <Combobox.Dropdown
          ref={dropdown}
          className={styles.dropdown}
          onKeyDown={(e) => {
            const boxes = [...(dropdown.current?.querySelectorAll<HTMLInputElement>('input[type="checkbox"]') ?? [])];
            if (e.key === 'Escape') {
              // The first Escape closes the dropdown and leaves the dialog open; the second is the dialog's.
              e.stopPropagation();
              combobox.closeDropdown();
              focusInput();
            } else if (e.key === 'Tab' && e.shiftKey && e.target === boxes[0]) {
              e.preventDefault();
              focusInput();
            } else if (e.key === 'Tab' && !e.shiftKey && e.target === boxes.at(-1)) {
              // Back on the input, and the browser's Tab then leads on from it.
              focusInput();
              combobox.closeDropdown();
            }
          }}
          onBlur={(e) => {
            if (!within(e.relatedTarget) && e.relatedTarget !== input.current) combobox.closeDropdown();
          }}
        >
          {hasRoutingTypes ? (
            <div className={styles.filters}>
              <Chip.Group multiple value={types} onChange={(v) => setTypes(v as RoutingType[])}>
                <Group gap="sm" wrap="nowrap" role="group" aria-labelledby={chipsId}>
                  <Text size="xs" c="dimmed" component="span" id={chipsId}>
                    Routing type
                  </Text>
                  {ROUTING_TYPES.map((t) => (
                    <Chip key={t} value={t} size="xs" variant="outline" data-mantine-stop-propagation>
                      {t.toLowerCase()}
                    </Chip>
                  ))}
                </Group>
              </Chip.Group>
            </div>
          ) : null}

          {/* A notice in place of the options is not an option, so it sits outside the listbox; the listbox is named,
              and it is the box that scrolls. */}
          {notice ? (
            <div className={styles.options}>{notice}</div>
          ) : (
            <Combobox.Options className={styles.options} aria-label={`${label ?? 'Target'} suggestions`} tabIndex={0}>
              {options.map((o) => {
                const p = partsOf(o, pick);
                const second = [p.destination, p.routing, p.nodes].filter(Boolean).join(', ');
                return (
                  <Combobox.Option
                    value={o.key}
                    key={o.key}
                    // Built explicitly: the visual row separates these with flex
                    // gaps, which a screen reader reads as one run-on word.
                    aria-label={p.spoken}
                  >
                    <div className={styles.option}>
                      <OptionName text={o.label} />
                      <span className={styles.figure}>{backlogPhrase(o.row.backlog, 'msg')}</span>
                      <span className={styles.meta}>{second}</span>
                    </div>
                  </Combobox.Option>
                );
              })}
            </Combobox.Options>
          )}
        </Combobox.Dropdown>
      </Combobox>
    </div>
  );
}
