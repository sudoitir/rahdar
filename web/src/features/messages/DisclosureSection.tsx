import { useId, type ReactNode, type Ref } from 'react';
import { Collapse, Text, Title, useMantineTheme } from '@mantine/core';
import { IconChevronDown } from '@tabler/icons-react';

import classes from './DisclosureSection.module.css';

/**
 * A titled card of the page whose body opens and closes from its heading, for configuration that most visits only
 * glance at: closed, it is one line with a summary beside the title, so the data above it keeps the page. The heading
 * is an h2 holding the one button (the disclosure pattern), and the open state belongs to the page, which opens it
 * when it sends the reader there. The body stays out of the reading order while closed.
 */
export function DisclosureSection({
  title,
  summary,
  description,
  open,
  onOpenChange,
  sectionRef,
  children,
}: Readonly<{
  title: string;
  /** What the closed card says beside its title, such as how many rules are on. */
  summary?: ReactNode;
  description?: ReactNode;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  sectionRef?: Ref<HTMLElement>;
  children: ReactNode;
}>) {
  const motion = useMantineTheme().other.motion as { base: number };
  const titleId = useId();
  const bodyId = useId();
  return (
    <section ref={sectionRef} className={classes.section} aria-labelledby={titleId}>
      <div className={classes.header}>
        <Title order={2} className={classes.title}>
          <button
            type="button"
            id={titleId}
            className={classes.toggle}
            aria-expanded={open}
            aria-controls={bodyId}
            onClick={() => onOpenChange(!open)}
          >
            <IconChevronDown size="1.125rem" className={classes.chevron} aria-hidden />
            {title}
          </button>
        </Title>
        {summary ? (
          <Text size="sm" component="span" className={classes.summary}>
            {summary}
          </Text>
        ) : null}
      </div>
      <Collapse
        expanded={open}
        id={bodyId}
        transitionDuration={motion.base}
        transitionTimingFunction="var(--as-ease-out)"
      >
        <div className={classes.body}>
          {description ? (
            <Text size="sm" component="div" className={classes.description}>
              {description}
            </Text>
          ) : null}
          {children}
        </div>
      </Collapse>
    </section>
  );
}
