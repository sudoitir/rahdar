import { useState, type FormEvent } from 'react';
import { Button, Input, Popover, TextInput } from '@mantine/core';
import { IconCheck, IconChevronDown, IconChevronLeft, IconChevronRight } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import { METRIC_RANGES } from './ranges.ts';
import { serverNow } from './time.ts';
import classes from './TimeControl.module.css';
import { displayZone, useDisplayZone, wallClockOf, zoneSuffix } from './timezone.ts';
import type { ShownWindow } from './useTimeWindow.ts';
import { parseMoment, RANGE_WORDS, windowLabel, type TimeWindow } from './window.ts';

/** The last whole minute, this many minutes ago. */
const lastMinute = (ago: number) => new Date((Math.floor(serverNow() / 60_000) - ago) * 60_000).toISOString();

const typed = (iso: string | undefined) => (iso ? wallClockOf(new Date(iso)).replace(/:00$/, '') : '');

/**
 * Two instants, typed or pasted. They start as the window on screen, so narrowing it is an edit; with none, as the last
 * hour, which also shows how a time is written.
 */
function Between({ shown, onApply }: Readonly<{ shown: ShownWindow; onApply: (next: TimeWindow) => void }>) {
  useDisplayZone();
  const zone = displayZone();
  const [from, setFrom] = useState(() => typed(shown.from ?? (shown.to ? undefined : lastMinute(60))));
  const [to, setTo] = useState(() => typed(shown.to ?? lastMinute(0)));
  const [errors, setErrors] = useState<{ from?: string; to?: string }>({});

  const submit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const start = parseMoment(from);
    const end = parseMoment(to);
    const wrong = 'Write it like 2026-12-24 14:00';
    const next = { from: start ? undefined : wrong, to: end ? undefined : wrong };
    if (start && end && Date.parse(end) <= Date.parse(start)) next.to = 'The end must come after the start';
    setErrors(next);
    if (next.from || next.to) {
      event.currentTarget.querySelectorAll('input')[next.from ? 0 : 1].focus();
      return;
    }
    onApply({ from: start!, to: end! });
  };

  return (
    <form className={classes.between} onSubmit={submit} noValidate>
      <TextInput
        label="From"
        value={from}
        error={errors.from}
        onChange={(e) => setFrom(e.currentTarget.value)}
        autoComplete="off"
        spellCheck={false}
      />
      <TextInput
        label="To"
        value={to}
        error={errors.to}
        onChange={(e) => setTo(e.currentTarget.value)}
        autoComplete="off"
        spellCheck={false}
      />
      <div className={classes.apply}>
        <span className={classes.zone}>{zone === 'UTC' ? 'UTC' : `${zone} (${zoneSuffix(serverNow(), zone)})`}</span>
        <Button type="submit" size="xs">
          Apply
        </Button>
      </div>
    </form>
  );
}

/**
 * The one control for time: the ranges that move with the clock, two exact instants, and a step to the window before or
 * after. What it chooses follows the operator to the next page that takes a time (`window.ts`).
 */
export function TimeControl({
  shown,
  exact = true,
  anyTime = false,
  label,
}: Readonly<{
  shown: ShownWindow;
  /** `false` for a page that can show only the ranges. */
  exact?: boolean;
  /** Offers no limit at all, for a list. */
  anyTime?: boolean;
  /** Written above the control, in a row of labelled filters. */
  label?: string;
}>) {
  useDisplayZone();
  const [opened, setOpened] = useState(false);
  const { window, from, to, live, choose } = shown;
  const pick = (next: TimeWindow | undefined) => {
    setOpened(false);
    choose(next);
  };
  // A step needs a window to step from.
  const steps = exact && window !== undefined;
  const width = from && to ? Date.parse(to) - Date.parse(from) : 0;
  const step = (by: -1 | 1) => {
    // The window after the last one is the present, never a stretch that has not happened.
    const end = Math.min(Date.parse(to!) + by * width, serverNow());
    choose({ from: new Date(end - width).toISOString(), to: new Date(end).toISOString() });
  };

  const control = (
    <div role="group" aria-label="Time" className={classes.control}>
      <Button.Group>
        {steps ? (
          <Button
            variant="default"
            size="xs"
            className={classes.step}
            aria-label="Earlier"
            disabled={width === 0}
            onClick={() => step(-1)}
          >
            <IconChevronLeft size={ICON.sm} aria-hidden />
          </Button>
        ) : null}
        <Popover
          opened={opened}
          onChange={setOpened}
          position={exact ? 'bottom-start' : 'bottom-end'}
          trapFocus
          returnFocus
        >
          <Popover.Target>
            <Button
              variant="default"
              size="xs"
              className={classes.trigger}
              aria-haspopup="dialog"
              aria-expanded={opened}
              rightSection={<IconChevronDown size={ICON.sm} aria-hidden className={classes.chevron} />}
              onClick={() => setOpened((o) => !o)}
            >
              {windowLabel(window)}
            </Button>
          </Popover.Target>
          <Popover.Dropdown className={classes.panel}>
            <div className={classes.ranges}>
              {anyTime ? (
                <button type="button" className={classes.range} aria-current={!window} onClick={() => pick(undefined)}>
                  Any time
                  <IconCheck size={ICON.sm} aria-hidden className={classes.check} />
                </button>
              ) : null}
              {METRIC_RANGES.map((range) => (
                <button
                  key={range}
                  type="button"
                  className={classes.range}
                  aria-current={window?.range === range}
                  onClick={() => pick({ range })}
                >
                  {RANGE_WORDS[range]}
                  <IconCheck size={ICON.sm} aria-hidden className={classes.check} />
                </button>
              ))}
            </div>
            {exact ? <Between shown={shown} onApply={pick} /> : null}
          </Popover.Dropdown>
        </Popover>
        {steps ? (
          <Button
            variant="default"
            size="xs"
            className={classes.step}
            aria-label="Later"
            disabled={live || width === 0 || Date.parse(to!) >= serverNow()}
            onClick={() => step(1)}
          >
            <IconChevronRight size={ICON.sm} aria-hidden />
          </Button>
        ) : null}
      </Button.Group>
    </div>
  );
  if (!label) return control;
  return (
    <Input.Wrapper label={label} labelElement="div" size="xs" className={classes.control}>
      {control}
    </Input.Wrapper>
  );
}
