import { useState } from 'react';
import {
  Button,
  Group,
  Text,
  Transition,
  useMantineTheme,
  VisuallyHidden,
  type MantineTransition,
} from '@mantine/core';
import { useBlocker } from '@tanstack/react-router';

import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { heldOf } from '../../ui/held.ts';
import { Notice } from '../../ui/Notice.tsx';
import { useSettingsDraft, type SettingsDraft } from './draftContext.ts';
import { plural } from './model.ts';
import { ReviewDialog } from './ReviewDialog.tsx';
import type { ApplyFlow } from './useApplyFlow.ts';
import classes from './Settings.module.css';

// Rises into place and fades; leaves faster than it came. Only opacity and transform move.
const RISE: MantineTransition = {
  in: { opacity: 1, transform: 'translateY(0)' },
  out: { opacity: 0, transform: 'translateY(0.5rem)' },
  transitionProperty: 'opacity, transform',
};

/**
 * The sticky footer that appears with the first edit: how much is unsaved and where, what applying it would
 * do, and Discard, Review and the primary action. It also guards leaving the page with unsaved edits.
 */
export function ApplyBar({ state }: Readonly<{ state: ApplyFlow }>) {
  const draft = useSettingsDraft();
  const [announcement, setAnnouncement] = useState('');
  const { primary, apply, review, setReview, openReview, submit, rows } = state;
  const motion = useMantineTheme().other.motion as { fast: number; base: number };
  const dirty = draft.changes.length > 0;
  // While the footer leaves, it keeps the figures it had rather than reading "0 unsaved changes".
  const [shown, setShown] = useState({ count: 0, categories: 0 });
  if (dirty && (shown.count !== draft.changes.length || shown.categories !== draft.changedIn.size)) {
    setShown({ count: draft.changes.length, categories: draft.changedIn.size });
  }
  const { count, categories } = dirty ? { count: draft.changes.length, categories: draft.changedIn.size } : shown;

  // Changing tab or search stays on this page and keeps the draft; anything else asks first.
  const blocker = useBlocker({
    shouldBlockFn: ({ current, next }) => dirty && current.pathname !== next.pathname,
    enableBeforeUnload: () => dirty,
    withResolver: true,
  });

  const denied = draft.preview?.outcome === 'DENY' ? draft.preview : undefined;
  const hold = draft.preview?.outcome === 'HOLD';
  const status = statusOf(draft);

  const discard = () => {
    draft.discard();
    setAnnouncement(`Discarded ${plural(count, 'unsaved change', 'unsaved changes')}.`);
  };

  return (
    <>
      <VisuallyHidden role="status">{announcement}</VisuallyHidden>
      <Transition
        mounted={dirty}
        transition={RISE}
        duration={motion.base}
        exitDuration={motion.fast}
        timingFunction="var(--as-ease)"
      >
        {(style) => (
          <section className={classes.footer} style={style} aria-label="Unsaved changes">
            {denied ? (
              <Notice tone="warning" title="These changes are not allowed">
                {denied.denyReason ?? 'An approval policy refuses this change set.'} Undo the changes it refuses, or
                discard the draft.
              </Notice>
            ) : null}
            <div className={classes.footerRow}>
              <div className={classes.footerSummary}>
                <Text size="sm" fw="strong">
                  {plural(count, 'unsaved change', 'unsaved changes')} in {plural(categories, 'category', 'categories')}
                </Text>
                <Text size="xs" c="dimmed" role="status">
                  {status}
                </Text>
              </div>
              <Group gap="sm" wrap="nowrap">
                <Button variant="subtle" size="sm" onClick={discard} disabled={apply.isPending}>
                  Discard
                </Button>
                <Button variant="default" size="sm" onClick={openReview} disabled={Boolean(denied) || apply.isPending}>
                  Review
                </Button>
                <Button size="sm" onClick={primary} loading={apply.isPending} disabled={Boolean(denied)}>
                  {hold ? 'Request approval…' : `Apply ${plural(count, 'change', 'changes')}`}
                </Button>
              </Group>
            </div>
          </section>
        )}
      </Transition>
      <ReviewDialog
        opened={review !== null}
        onClose={() => setReview(null)}
        rows={rows}
        mode={review?.mode ?? 'apply'}
        preview={draft.preview}
        pending={apply.isPending}
        error={review && apply.error && !heldOf(apply.error) ? apply.error : null}
        onSubmit={submit}
      />
      <ConfirmDialog
        opened={blocker.status === 'blocked'}
        onClose={() => blocker.reset?.()}
        title="Leave with unsaved changes?"
        consequence={
          <Text size="sm">
            {plural(count, 'setting change is', 'setting changes are')} not applied yet. Leaving discards{' '}
            {count === 1 ? 'it' : 'them'}; stay to apply or review {count === 1 ? 'it' : 'them'} first.
          </Text>
        }
        confirmLabel="Discard and leave"
        dismissLabel="Stay on this page"
        onConfirm={() => blocker.proceed?.()}
      />
    </>
  );
}

/** What applying the draft would do, in a line: what blocks it, or what the current preview says. */
function statusOf(draft: SettingsDraft): string {
  const invalid = draft.invalidKeys.length;
  const outcome = draft.previewCurrent ? draft.preview?.outcome : undefined;
  if (invalid > 0) return `${plural(invalid, 'value needs', 'values need')} fixing before the changes can apply.`;
  if (draft.previewError)
    return 'Rahdar could not check whether these changes need approval. Applying still asks the server.';
  if (!outcome) return 'Checking what applying would do…';
  if (outcome === 'HOLD') {
    return draft.preview?.policyLabel
      ? `Needs approval under “${draft.preview.policyLabel}”.`
      : 'Needs approval by a second person.';
  }
  if (outcome === 'RUN') return 'Applies at once, with no restart.';
  return 'Not allowed.';
}
