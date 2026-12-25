import type { ApiError } from '../../kernel/api/request.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import type { AffectedView, DryRunView, InDoubtView, MessageActionKind, PartialView } from './api.ts';
import { formatNumber } from '../../ui/number.ts';

/** Every message operation's verb in its three forms, so a toast names it as its button does. */
export const VERBS: Record<MessageActionKind | 'send' | 'purge' | 'produce', ActionVerb> = {
  move: { verb: 'Move', past: 'Moved', progressive: 'Moving' },
  retry: { verb: 'Retry', past: 'Retried', progressive: 'Retrying' },
  delete: { verb: 'Delete', past: 'Deleted', progressive: 'Deleting' },
  expire: { verb: 'Expire', past: 'Expired', progressive: 'Expiring' },
  produce: { verb: 'Produce', past: 'Produced', progressive: 'Producing' },
  send: { verb: 'Send', past: 'Sent', progressive: 'Sending' },
  purge: { verb: 'Purge', past: 'Purged', progressive: 'Purging' },
};

/** Whether the operation destroys messages, which is confirmed by typing the subscription's name. */
export const destroys = (action: MessageActionKind): boolean => action === 'delete' || action === 'expire';

export const messageCount = (n: number): string => `${formatNumber(n)} message${n === 1 ? '' : 's'}`;

/**
 * Announces how an operation ended: done everywhere, or stopped part-way (the outcome that matters
 * most, because the part done cannot be undone and the operator needs to know which ids are left).
 * A dry run changes nothing and says nothing.
 */
export function announceResult(
  kind: MessageActionKind | 'purge',
  subscriptionName: string,
  result: AffectedView | DryRunView | PartialView | InDoubtView,
  requested: number,
): void {
  if ('cap' in result) return;
  if ('inDoubt' in result) {
    notify.inDoubt({
      action: VERBS[kind],
      subject: `messages in subscription "${subscriptionName}"`,
      detail: result.detail,
    });
    return;
  }
  if ('notDone' in result) {
    if (result.affectedCount === 0 && result.notDone.length === 0 && result.unconfirmed.length > 0) {
      notify.inDoubt({
        action: VERBS[kind],
        subject: `${messageCount(result.unconfirmed.length)} in subscription "${subscriptionName}"`,
        detail: `${result.error} Messages: ${result.unconfirmed.join(', ')}.`,
      });
      return;
    }
    const past = VERBS[kind].past.toLowerCase();
    const left = result.notDone.length > 0 ? ` Not ${past}: ${result.notDone.join(', ')}.` : '';
    let next = '';
    if (result.unconfirmed.length > 0) {
      next = ` Not confirmed, so check them before trying again: ${result.unconfirmed.join(', ')}.`;
    } else if (result.notDone.length > 0) {
      next = ' Select them again to retry.';
    }
    notify.partial({
      action: VERBS[kind],
      subject: `${formatNumber(result.affectedCount)} of ${messageCount(requested)}`,
      reached: `subscription "${subscriptionName}"`,
      next: `${result.error}${left}${next}`,
    });
    return;
  }
  if (result.skippedCount > 0) {
    notify.succeeded({
      action: VERBS[kind],
      subject: `subscription "${subscriptionName}", passing over ${formatNumber(result.skippedCount)} record${result.skippedCount === 1 ? '' : 's'}`,
    });
    return;
  }
  notify.succeeded({
    action: VERBS[kind],
    subject: `${messageCount(result.affectedCount)} in subscription "${subscriptionName}"`,
  });
}

/** Announces that an operation did not happen, with its cause and what to do next. */
export function announceFailure(kind: keyof typeof VERBS, subject: string, error: ApiError, onHeld?: () => void): void {
  notify.settle(error, {
    action: VERBS[kind],
    subject,
    cause: error.message,
    next: 'Check the audit log for what ran, then try again.',
    onHeld,
  });
}
