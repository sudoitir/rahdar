import { useId, useState, type ReactNode } from 'react';
import { Link } from '@tanstack/react-router';
import { ActionIcon, Popover, Text, VisuallyHidden } from '@mantine/core';
import { IconQuestionMark } from '@tabler/icons-react';

import linkClasses from '../../ui/InlineLink.module.css';
import { Section } from '../../ui/Section.tsx';
import classes from './Panel.module.css';
import { ICON } from '../../ui/icons.ts';

/**
 * The one chrome of every Dashboard panel, over `ui/Section` (an SDK export, so it does not change): the title, a
 * one-sentence explanation an operator reaches by keyboard, how fresh it is, how much of the whole it shows, and a
 * link to the full view. Each part is optional except the title and the explanation.
 *
 * <p>The explanation is a "?" button that opens a popover (Enter or Space opens, Escape closes, focus returns), and
 * the same sentence is read as the button's description, so a screen reader hears it without opening anything.
 */
export function Panel({
  title,
  about,
  asOf,
  bound,
  to,
  linkLabel,
  children,
}: Readonly<{
  title: string;
  /** One sentence: what this panel shows and what it leaves out. */
  about: string;
  /** How fresh the panel is, such as "Read 6s ago" or "1 min buckets". */
  asOf?: ReactNode;
  /** What part of the whole is shown, such as "8 of 23" or "10 · 34 more". */
  bound?: ReactNode;
  /** The panel's full view, with the words of its link. */
  to?: string;
  linkLabel?: string;
  children?: ReactNode;
}>) {
  const [opened, setOpened] = useState(false);
  const describedBy = useId();
  return (
    <Section
      title={title}
      variant="card"
      headingLevel={2}
      // The explanation and the link stay on the title's line in a narrow card, so every panel's header is one row.
      actionsBeside
      // Under the title and always laid out, even before a read: a caption that arrives with the data grows the line
      // towards its end and moves nothing, where on the end side it pushed the header's controls.
      description={
        <span className={classes.meta}>
          {asOf ? <span>{asOf}</span> : null}
          {bound ? <span>{bound}</span> : null}
        </span>
      }
      actions={
        <div className={classes.controls}>
          <Popover
            opened={opened}
            onChange={setOpened}
            width="18rem"
            position="bottom-end"
            withArrow
            shadow="md"
            trapFocus
            returnFocus
          >
            <Popover.Target>
              <ActionIcon
                variant="subtle"
                color="var(--as-text-dimmed)"
                size="sm"
                className={classes.about}
                aria-label={`About ${title}`}
                aria-describedby={describedBy}
                aria-haspopup="dialog"
                aria-expanded={opened}
                onClick={() => setOpened((o) => !o)}
              >
                <IconQuestionMark size={ICON.md} aria-hidden />
              </ActionIcon>
            </Popover.Target>
            <Popover.Dropdown aria-label={`About ${title}`} tabIndex={-1}>
              <Text size="xs">{about}</Text>
            </Popover.Dropdown>
          </Popover>
          <VisuallyHidden id={describedBy}>{about}</VisuallyHidden>
          {to ? (
            <Link to={to} className={`${linkClasses.link} ${classes.link}`}>
              {linkLabel ?? 'Open'}
            </Link>
          ) : null}
        </div>
      }
    >
      {children}
    </Section>
  );
}
