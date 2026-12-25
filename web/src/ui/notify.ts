import { createElement, Fragment } from 'react';
import { notifications, notificationsStore } from '@mantine/notifications';

import { isOutcomeUnknown, readGateRefusal } from './errorReading.tsx';
import { heldOf, type Held } from './held.ts';
import { HeldRequestLink } from './HeldRequestLink.tsx';
import { Mark, ToastLine, type ToastMark } from './ToastParts.tsx';

/**
 * The three forms of one action's verb, so a mutation's toast names it as its button does: the
 * button "Delete" is followed by "Deleting…", then "Deleted". Written out rather than derived,
 * because English inflection is irregular.
 */
export type ActionVerb = Readonly<{
  /** As on the control, such as "Delete". */
  verb: string;
  /** The outcome, such as "Deleted". */
  past: string;
  /** While it runs, such as "Deleting". */
  progressive: string;
}>;

type Notice = Readonly<{
  action: ActionVerb;
  /** What the action acts on, such as `subscription "orders"`. */
  subject: string;
}>;

/** Settles the toast that {@link notify.pending} returned: that same toast becomes the outcome. */
type Settles = Readonly<{ pendingId?: string }>;

const TONES: Record<ToastMark, string> = {
  ok: '--as-ok',
  info: '--as-accent',
  waiting: '--as-accent',
  warning: '--as-warning',
  danger: '--as-danger',
};

// A toast's mark and edge take their tone from the semantic layer; the words carry the meaning.
const look = (mark: ToastMark) => ({
  icon: createElement(Mark, { of: mark }),
  style: { '--notification-color': `var(${TONES[mark]})` },
});

// Mantine renders every toast as role="alert" (assertive). Only a failure should interrupt a screen
// reader, so everything else is role="status" (polite).
const POLITE = 'status';
const ASSERTIVE = 'alert';

/** Long enough to read and see the edge settle; a failure never closes by itself. */
const SUCCEEDED_MS = 6000;
/** A copy is confirmed and gone. */
const COPIED_MS = 2500;
/** Long enough to read what changed, change one's mind and reach the button. */
const UNDO_MS = 10_000;
/** Taking a change back. */
const UNDO: ActionVerb = { verb: 'Undo', past: 'Put back', progressive: 'Putting back' };
/** A held operation's toast carries a link to follow, so it stays long enough to reach it (and pauses on hover). */
const HELD_MS = 15_000;

/**
 * Shows an outcome. With the id of a pending toast, that toast turns into the outcome where it stands, so the eye
 * does not lose it and the others do not move. Every field the pending one set is set again.
 */
function show({ pendingId }: Settles, toast: Parameters<typeof notifications.show>[0]) {
  if (!pendingId) return notifications.show(toast);
  const { notifications: shown, queue } = notificationsStore.getState();
  // Dismissed meanwhile: the outcome is still said.
  if (![...shown, ...queue].some(({ id }) => id === pendingId)) return notifications.show(toast);
  notifications.update({ title: undefined, loading: false, withCloseButton: true, ...toast, id: pendingId });
  return pendingId;
}

/**
 * One helper for the four outcomes of a mutation (pending, succeeded, failed, partial), and in doubt, over
 * Mantine's notifications, which must be mounted once at the root.
 *
 * <ul>
 *   <li>Every line names the outcome with the action's own verb ({@link ActionVerb}).
 *   <li>Pending and succeeded are announced politely. Failed and partial are announced
 *       assertively and stay until dismissed, because each carries a next step to act on.
 *   <li>A failure states its cause and the next action; both are required.
 *   <li>An operation held for approval is a fifth outcome, not a failure: {@link notify.held} says it was sent
 *       and links to the request. {@link notify.settle} routes a mutation's error to it, to
 *       {@link notify.inDoubt} when the broker did not confirm the change, or to {@link notify.failed}, so every mutation's error handler goes through `settle`.
 *   <li>A toast that stays until dismissed can be dismissed by the caller with {@link notify.dismiss},
 *       such as a failure the operator has since fixed by retrying.
 * </ul>
 */
export const notify = {
  /** The action is running. Returns the toast's id; pass it as `pendingId` to the outcome. */
  pending({ action, subject }: Notice): string {
    return notifications.show({
      message: `${action.progressive} ${subject}…`,
      loading: true,
      autoClose: false,
      withCloseButton: false,
      role: POLITE,
      ...look('info'),
    });
  },

  /** The action finished everywhere. With its `operation`, the toast links to the page that can put it back. */
  succeeded({ action, subject, pendingId, operation }: Notice & Settles & Readonly<{ operation?: string }>) {
    const done = `${action.past} ${subject}`;
    return show(
      { pendingId },
      {
        message: operation
          ? createElement(
              Fragment,
              null,
              `${done}. `,
              createElement(HeldRequestLink, { id: operation, label: 'View operation' }),
            )
          : done,
        autoClose: operation ? HELD_MS : SUCCEEDED_MS,
        role: POLITE,
        ...look('ok'),
      },
    );
  },

  /** The action did not happen. `cause` says why; `next` says what to do. */
  failed({ action, subject, pendingId, cause, next }: Notice & Settles & Readonly<{ cause: string; next: string }>) {
    return show(
      { pendingId },
      {
        title: `Could not ${action.verb.toLowerCase()} ${subject}`,
        message: `${cause} ${next}`,
        autoClose: false,
        role: ASSERTIVE,
        ...look('danger'),
      },
    );
  },

  /**
   * The action reached some of what it was asked to. `reached` says how far, such as "2 of 3
   * nodes" (omit it when the subject already says so: "1 of 2 tasks of orders"); `next` says what is left to do.
   */
  partial({
    action,
    subject,
    pendingId,
    reached,
    next,
  }: Notice & Settles & Readonly<{ reached?: string; next: string }>) {
    return show(
      { pendingId },
      {
        title: reached ? `${action.past} ${subject} on ${reached}` : `${action.past} ${subject}`,
        message: next,
        autoClose: false,
        role: ASSERTIVE,
        ...look('warning'),
      },
    );
  },

  /**
   * The action may or may not have happened: it left, and the broker's confirmation never came back. Neither a
   * success nor a failure, so it stays until dismissed and says what to check before trying again.
   */
  inDoubt({ action, subject, pendingId, detail }: Notice & Settles & Readonly<{ detail: string }>) {
    return show(
      { pendingId },
      {
        title: `Not confirmed: ${action.progressive.toLowerCase()} ${subject}`,
        message: detail,
        autoClose: false,
        role: ASSERTIVE,
        ...look('warning'),
      },
    );
  },

  /**
   * The action was sent for approval instead of running: it waits for a second person, and the toast links to
   * its request. Announced politely, because nothing went wrong.
   */
  held({ id, summary, pendingId }: Held & Settles) {
    return show(
      { pendingId },
      {
        title: 'Sent for approval',
        message: createElement(
          Fragment,
          null,
          `${summary} waits for a second person. `,
          createElement(HeldRequestLink, { id }),
        ),
        autoClose: HELD_MS,
        role: POLITE,
        ...look('waiting'),
      },
    );
  },

  /**
   * Settles a mutation that threw: a held operation becomes {@link notify.held}, an approval gate refusal a
   * failure in the gate's own words, and anything else {@link notify.failed} as given. `onHeld` runs when it was
   * held, so a dialog that closes on success closes then too: the request waits elsewhere, and leaving the
   * dialog open and armed invites submitting it again.
   */
  settle(error: unknown, failure: Notice & Settles & Readonly<{ cause: string; next: string; onHeld?: () => void }>) {
    const held = heldOf(error);
    if (held) {
      failure.onHeld?.();
      return notify.held({ ...held, pendingId: failure.pendingId });
    }
    if (isOutcomeUnknown(error)) {
      return notify.inDoubt({ ...failure, detail: failure.cause });
    }
    const refusal = readGateRefusal(error);
    if (refusal && typeof refusal.next === 'string') {
      return notify.failed({ ...failure, cause: refusal.cause, next: refusal.next });
    }
    return notify.failed(failure);
  },

  /**
   * A feature the cluster cannot do was asked for, by a shortcut. It is not an error: it says so, why, and offers the
   * place that lists the reason and how to turn it on (ADR-0258).
   */
  unavailable({ subject, reason, onSeeWhy }: Readonly<{ subject: string; reason: string; onSeeWhy: () => void }>) {
    return notifications.show({
      message: createElement(ToastLine, {
        label: 'See why',
        onAct: onSeeWhy,
        text: `${subject} is not available on this cluster. ${reason}`.trim(),
      }),
      autoClose: SUCCEEDED_MS,
      role: POLITE,
      ...look('info'),
    });
  },

  /**
   * A change that was made and can be taken back: the toast says what changed and carries Undo. It closes itself after
   * a while, like any success; the change stands unless Undo is pressed first. Only for what this app itself holds and can
   * put back as it was, never for a change on a broker.
   *
   * An `onUndo` that asks the server returns its promise and names its `subject`: a second toast then says that it was
   * put back, or that it was not. The promise is `mutateAsync`'s, because the part that made the change may be gone.
   */
  undoable({
    message,
    subject,
    onUndo,
  }: Readonly<
    { message: string } & (
      { subject?: undefined; onUndo: () => void } | { subject: string; onUndo: () => Promise<unknown> }
    )
  >) {
    const id = notifications.show({
      message: createElement(ToastLine, {
        label: 'Undo',
        onAct: () => {
          notifications.hide(id);
          if (subject === undefined) {
            onUndo();
            return;
          }
          const pendingId = notify.pending({ action: UNDO, subject });
          onUndo().then(
            () => notify.succeeded({ action: UNDO, subject, pendingId }),
            (error: unknown) =>
              notify.settle(error, {
                action: UNDO,
                subject,
                pendingId,
                cause: error instanceof Error ? error.message : 'The change could not be taken back.',
                next: 'The change still stands.',
              }),
          );
        },
        text: message,
      }),
      autoClose: UNDO_MS,
      role: POLITE,
      ...look('ok'),
    });
    return id;
  },

  /** Something was put on the clipboard, or could not be: a confirmation, not an interruption. */
  copied({ message, failed = false }: Readonly<{ message: string; failed?: boolean }>) {
    return notifications.show({
      message,
      autoClose: failed ? SUCCEEDED_MS : COPIED_MS,
      role: POLITE,
      ...look(failed ? 'warning' : 'ok'),
    });
  },

  /**
   * Something about this page the operator has to know and may act on when it suits them, such as a reload. Said
   * once per `id`, and it stays until dismissed.
   */
  standing({
    id,
    title,
    message,
    warning = false,
    action,
  }: Readonly<{
    id: string;
    title: string;
    message: string;
    warning?: boolean;
    action?: Readonly<{ label: string; onAct: () => void }>;
  }>) {
    return notifications.show({
      id,
      title,
      message: action ? createElement(ToastLine, { ...action, text: message }) : message,
      autoClose: false,
      role: POLITE,
      ...look(warning ? 'warning' : 'info'),
    });
  },

  /** Closes a toast by the id one of the outcomes returned. */
  dismiss(id: string) {
    notifications.hide(id);
  },
};
