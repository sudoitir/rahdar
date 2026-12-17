import { useEffect, useId, useRef, type ReactNode } from 'react';
import { Button, Group, Modal, Stack, Text, useMantineTheme } from '@mantine/core';

import { DialogActions } from './DialogActions.tsx';
import { HoldToConfirm } from './HoldToConfirm.tsx';
import classes from './ConfirmDialog.module.css';

/**
 * Confirmation before an action that cannot be taken back (non-negotiable #2). The dialog states
 * the consequence first and names the action on its button.
 *
 * <ul>
 *   <li>With `tone="danger"` the action is confirmed by pressing and holding the button until it
 *       fills ({@link HoldToConfirm}), never by a click or by typing; use it for anything that removes
 *       or overwrites. The button names the action and its count, such as "Delete 37 subscriptions".
 *   <li>Focus enters the dialog on Cancel, Escape closes it, and focus returns to the control that
 *       opened it.
 *   <li>While `pending` the button is busy and cannot be pressed again, and the dialog stays
 *       open: Escape, the overlay and Cancel are inert until the caller settles it.
 *   <li>With `blocked` the button cannot be armed, and the reason is stated beside it; the dialog
 *       can still be dismissed.
 *   <li>With `result` the confirm controls are replaced by the outcome, so one dialog carries the
 *       confirmation and then what happened. Focus moves to the outcome, the only button left is
 *       Close, and closing returns focus to the control that opened the dialog.
 * </ul>
 */
export function ConfirmDialog({
  opened,
  onClose,
  title,
  consequence,
  confirmLabel,
  dismissLabel = 'Cancel',
  tone = 'default',
  hold = false,
  pending = false,
  blocked,
  result,
  size = 'md',
  align = 'center',
  scroll = 'body',
  reviewAgain,
  disarmed = false,
  resultOnly = false,
  onConfirm,
}: ConfirmDialogProps) {
  const theme = useMantineTheme();
  const color = tone === 'danger' ? 'signal' : theme.primaryColor;
  const reasonId = useId();
  const outcome = useRef<HTMLFieldSetElement>(null);
  const done = result !== undefined && result !== null;
  // The confirm button that held focus is gone: the outcome takes it, so the keyboard stays in the dialog.
  useEffect(() => {
    if (done) {
      outcome.current?.focus({ preventScroll: true });
      outcome.current?.scrollIntoView?.({ block: 'start' });
    }
  }, [done]);
  const cancelRef = useRef<HTMLButtonElement>(null);
  // Cancel is inert while the caller is busy, such as while the estimate the dialog states is taken, and an
  // inert button cannot hold focus: the dialog that opened in that moment gave it to the page. When the caller
  // settles and focus is not in the dialog, it is Cancel's, as it is when the dialog opens idle.
  useEffect(() => {
    if (!opened || pending || done) return;
    const button = cancelRef.current;
    const dialog = button?.closest('[role="dialog"]');
    if (button && dialog && !dialog.contains(document.activeElement)) button.focus();
  }, [opened, pending, done]);
  const cancel = (
    <Button
      ref={cancelRef}
      variant="default"
      data-autofocus={done ? undefined : true}
      disabled={pending}
      onClick={onClose}
    >
      {done ? 'Close' : dismissLabel}
    </Button>
  );
  let reason: ReactNode = null;
  if (blocked && reviewAgain) {
    // What was reviewed has changed: the way on is one press, beside the words, with no warning edge to stray.
    reason = (
      <Group id={reasonId} gap="sm" justify="space-between" wrap="nowrap" align="center">
        <Text size="sm">{blocked}</Text>
        <Button size="xs" variant="default" onClick={reviewAgain} style={{ flexShrink: 0 }}>
          Review again
        </Button>
      </Group>
    );
  } else if (blocked) {
    reason = (
      <Text id={reasonId} size="sm" className={classes.blocked}>
        {blocked}
      </Text>
    );
  }
  let controls: ReactNode;
  if (done) {
    controls = (
      <>
        <fieldset ref={outcome} aria-label="Result" tabIndex={-1} className={classes.outcome}>
          {result}
        </fieldset>
        <DialogActions>{cancel}</DialogActions>
      </>
    );
  } else if (tone === 'danger' || hold) {
    controls = (
      <>
        {reason}
        <HoldToConfirm
          label={confirmLabel}
          loading={pending}
          disabled={Boolean(blocked) || disarmed}
          disabledHint={
            blocked
              ? reviewAgain
                ? 'Review again to re-arm.'
                : 'Resolve the reason above to arm this.'
              : disarmed
                ? ''
                : undefined
          }
          describedBy={blocked ? reasonId : undefined}
          tone={tone}
          onConfirm={onConfirm}
        />
        <DialogActions>{cancel}</DialogActions>
      </>
    );
  } else {
    controls = (
      <>
        {reason}
        <DialogActions>
          {cancel}
          <Button
            color={color}
            loading={pending}
            disabled={Boolean(blocked) || disarmed}
            aria-describedby={blocked ? reasonId : undefined}
            onClick={onConfirm}
          >
            {confirmLabel}
          </Button>
        </DialogActions>
      </>
    );
  }
  return (
    <Modal
      opened={opened}
      onClose={onClose}
      title={title}
      size={size}
      centered={align === 'center'}
      withCloseButton={false}
      closeOnEscape={!pending}
      closeOnClickOutside={!pending}
    >
      <Stack gap="md" aria-busy={pending}>
        {done && resultOnly ? null : (
          <Text
            component="div"
            size="sm"
            className={scroll === 'dialog' ? `${classes.consequence} ${classes.whole}` : classes.consequence}
            tabIndex={0}
            role="region"
            aria-label="What this will do"
          >
            {consequence}
          </Text>
        )}
        {controls}
      </Stack>
    </Modal>
  );
}

export type ConfirmDialogProps = Readonly<{
  opened: boolean;
  onClose: () => void;
  /** The action as a plain line, such as "Delete subscription". */
  title: string;
  /** What it affects: the resource, the nodes and how much data goes. */
  consequence: ReactNode;
  /** The exact action, such as "Delete subscription". */
  confirmLabel: string;
  /** A wider dialog for a consequence that holds a table. */
  size?: 'md' | 'lg';
  /** `top` keeps the top edge where it opened, for a consequence that grows as it is read; the default centres it. */
  align?: 'center' | 'top';
  /**
   * What scrolls when the consequence is long: `body` (the default) the consequence in a box above the hold, which keeps the hold
   * in view; `dialog` the whole dialog in the window, for a review of tables that must keep their natural height.
   */
  scroll?: 'body' | 'dialog';
  /**
   * With `blocked`, a "Review again" button beside the reason, for a review whose state changed: it asks for the review
   * to be read afresh.
   */
  reviewAgain?: () => void;
  /**
   * The hold cannot be armed, and the dialog says why elsewhere (an outcome banner with its own Review again): no reason line
   * and no hint, so the message is said once.
   */
  disarmed?: boolean;
  /** With a `result`, drop the consequence: the outcome leads the dialog, and what was reviewed is no longer news. */
  resultOnly?: boolean;
  /**
   * The button that dismisses without acting; defaults to "Cancel". Name what is kept, such as "Keep
   * request", when the action itself is a cancel, so the two buttons never both read "Cancel".
   */
  dismissLabel?: string;
  /** `danger` for an action that removes or overwrites, confirmed by holding; defaults to `default`. */
  tone?: 'default' | 'danger';
  /** Hold to confirm without the danger colour, for a create that is not destruction. */
  hold?: boolean;
  /** The action is running: the button is busy and the dialog cannot be dismissed. */
  pending?: boolean;
  /**
   * Why the action cannot be armed right now, in a sentence that says what to do about it. The button
   * is disabled and the reason is shown beside it, in words; Cancel and Escape still dismiss.
   */
  blocked?: string;
  /**
   * What happened, once the action ran: replaces the confirm controls, leaving Close. Pass the
   * outcome as a `Notice`, an `ErrorState` or a `NodeOutcomeSummary`.
   */
  result?: ReactNode;
  onConfirm: () => void;
}>;
