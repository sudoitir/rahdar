import { Button } from '@mantine/core';
import { IconAlertTriangle, IconCheck, IconClock, IconExclamationCircle, IconInfoCircle } from '@tabler/icons-react';

import { ICON } from './icons.ts';
import classes from './ToastParts.module.css';

const MARKS = {
  ok: IconCheck,
  info: IconInfoCircle,
  waiting: IconClock,
  warning: IconAlertTriangle,
  danger: IconExclamationCircle,
} as const;

export type ToastMark = keyof typeof MARKS;

/** The outcome's mark. It stands where the spinner stood, so the words do not move when an action settles. */
export function Mark({ of }: Readonly<{ of: ToastMark }>) {
  const Icon = MARKS[of];
  return (
    <span className={classes.mark}>
      <Icon size={ICON.lg} stroke={1.75} aria-hidden />
    </span>
  );
}

/** A toast's words with its one action at the end of the line. */
export function ToastLine({ text, label, onAct }: Readonly<{ text: string; label: string; onAct: () => void }>) {
  return (
    <span className={classes.line}>
      <span className={classes.words}>{text}</span>
      <Button size="compact-sm" variant="default" className={classes.action} onClick={onAct}>
        {label}
      </Button>
    </span>
  );
}
