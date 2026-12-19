import { useEffect, useRef, useState, type ReactNode } from 'react';
import { Paper, Stack, Text } from '@mantine/core';

import { branding } from '../../branding.ts';
import { PageHeader } from '../../ui/PageHeader.tsx';
import classes from './PublicLayout.module.css';

interface CardProps {
  /** The screen's h1: "Sign in", "Two-step verification", "Change your password", "Set up two-step verification". */
  title: string;
  /** One sentence under the title. */
  description?: ReactNode;
  /** "Step 2 of 2" on the second factor; absent elsewhere. */
  step?: { current: number; total: number };
  /** `narrow` (sign-in, second factor, password): min(100%, 24rem); `wide` (enrolment): min(100%, 36rem). */
  width?: 'narrow' | 'wide';
  children: ReactNode;
}

/**
 * The one layout of every screen outside the console: sign-in, the second factor, a forced or voluntary password
 * change, and enrolling a second factor (ADR-0270). One `main`, one h1, a card anchored near the top of the window,
 * so a card that grows grows downward and never moves what is above it. Notices (a session that ended, a refused
 * attempt) are children, the first of them, between the header and the form.
 */
export function PublicLayout({
  footer,
  ...card
}: Readonly<
  CardProps & {
    /** Below the card, centred, dimmed: "Sign out" on enrolment, "Back to your account" on a voluntary password change. */
    footer?: ReactNode;
  }
>) {
  return (
    <main className={classes.screen}>
      <PublicCard {...card} />
      {footer ? <div className={classes.footer}>{footer}</div> : null}
    </main>
  );
}

/**
 * The card of the layout, without the window around it (the design-system page shows it inside its own `main`).
 * It keeps the tallest height it has had while the screen is open (`min-block-size`, from a `ResizeObserver`,
 * never shrinking), so going from the password to the second factor and back does not make it jump, and the submit
 * button stays where it was.
 */
export function PublicCard({ title, description, step, width = 'narrow', children }: Readonly<CardProps>) {
  const card = useRef<HTMLDivElement>(null);
  const [held, setHeld] = useState(0);

  useEffect(() => {
    const element = card.current;
    if (!element || typeof ResizeObserver === 'undefined') return;
    const hold = () => setHeld((tallest) => Math.max(tallest, element.getBoundingClientRect().height));
    hold();
    const observer = new ResizeObserver(hold);
    observer.observe(element);
    return () => observer.disconnect();
  }, []);

  return (
    <Paper
      ref={card}
      p="xl"
      radius="md"
      withBorder
      className={classes.card}
      data-width={width}
      style={{ minBlockSize: held > 0 ? held : undefined }}
    >
      <div className={classes.brand}>
        <img src="/favicon.svg" alt="" width={32} height={32} />
        <span>{branding.productName}</span>
      </div>
      <PageHeader
        title={title}
        description={description}
        meta={
          step ? (
            <Text size="xs" component="span">
              Step {step.current} of {step.total}
            </Text>
          ) : undefined
        }
      />
      <Stack gap="md" className={classes.body}>
        {children}
      </Stack>
    </Paper>
  );
}
