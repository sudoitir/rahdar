import { useId, type ReactNode } from 'react';
import { Radio } from '@mantine/core';

import classes from './ChoiceCards.module.css';

export interface Choice<V extends string> {
  value: V;
  label: string;
  /** What tells it from the others, in a few words. */
  about: string;
  icon: ReactNode;
}

/** A choice among a few things that differ in kind, each with its mark and what it is. For short words use `KindField`. */
export function ChoiceCards<V extends string>({
  label,
  choices,
  value,
  onChange,
}: Readonly<{ label: string; choices: readonly Choice<V>[]; value: V; onChange: (next: V) => void }>) {
  const id = useId();
  return (
    <Radio.Group aria-label={label} value={value} onChange={(next) => onChange(next as V)}>
      <div className={classes.cards}>
        {choices.map((choice) => (
          <Radio.Card
            key={choice.value}
            value={choice.value}
            className={classes.card}
            aria-labelledby={`${id}${choice.value}`}
            aria-describedby={`${id}${choice.value}-about`}
          >
            <span className={classes.icon} aria-hidden>
              {choice.icon}
            </span>
            <span className={classes.label} id={`${id}${choice.value}`}>
              {choice.label}
            </span>
            <span className={classes.about} id={`${id}${choice.value}-about`}>
              {choice.about}
            </span>
          </Radio.Card>
        ))}
      </div>
    </Radio.Group>
  );
}
