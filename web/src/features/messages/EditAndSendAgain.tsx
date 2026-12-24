import { useMemo, useState } from 'react';
import { Text } from '@mantine/core';

import type { HostedDialogProps, MessageTarget } from '../../kernel/actions/types.ts';
import { nameOf, subscriptionRef } from '../../kernel/api/resourceId.ts';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { useRoleIds } from '../clusters/index.ts';
import {
  DestinationPicker,
  targetIdOf,
  useSubscription,
  useSubscriptions,
  type SubscriptionView,
} from '../resources/index.ts';
import { useMessageDetail, type MessageDetailView } from './api.ts';
import { ProduceRecord } from './ProduceRecord.tsx';
import { produceDraftOf, sendDraftOf } from './resend.ts';
import { SendMessage } from './SendMessage.tsx';

const TITLE = 'Edit and send again';

type Props = HostedDialogProps & { clusterId: string; target: MessageTarget };

/** The message as it was first read: a refresh while the form is open must not undo what was typed. */
function useOriginal(clusterId: string, target: MessageTarget) {
  const [held, setHeld] = useState<MessageDetailView>();
  const read = useMessageDetail(
    clusterId,
    target.subscription.name,
    held ? null : target.position,
    target.node,
    target.listedOn?.filter,
    target.partition,
    target.subscription.id,
    target.listedOn,
  );
  if (read.data && !held) setHeld(read.data);
  const waiting = held ? undefined : read.isError ? (
    <ErrorState error={read.error} onRetry={() => void read.refetch()} />
  ) : (
    <LoadingState label="Reading the message" blockSize="20rem" />
  );
  return { original: held, waiting };
}

function Missing({ missing }: Readonly<{ missing: string[] }>) {
  if (missing.length === 0) return null;
  return (
    <Notice tone="warning" title="Not everything could be copied">
      {`Left out: ${missing.join(', ')}. Add what the new message needs.`}
    </Notice>
  );
}

function Stays({ target, what }: Readonly<{ target: MessageTarget; what: 'message' | 'record' }>) {
  return <Text size="sm">{`Sends a new ${what}. The original stays in ${target.subscription.name}.`}</Text>;
}

/** One message of a queue, opened in the send form as it was, to go where it came from or anywhere else. */
export function SendAgain({ clusterId, target, opened, onClose }: Props) {
  const source = target.subscription;
  const ids = useRoleIds(clusterId);
  const { original, waiting } = useOriginal(clusterId, target);
  const draft = useMemo(() => (original ? sendDraftOf(original) : undefined), [original]);
  const { subscription } = useSubscription(clusterId, source.id);
  // A message with no word of its origin goes back to its own queue, unless that is where the failed ones are kept.
  const suggested = draft?.origin ?? (subscription?.deadLetter ? '' : source.name);
  const [typed, setTyped] = useState<string>();
  const [picked, setPicked] = useState<SubscriptionView | null>(null);
  const [error, setError] = useState<string>();
  const name = (typed ?? suggested).trim();
  // The id of a suggested name: its kind is the broker's to say, not to be guessed from the name.
  const named = useSubscriptions(clusterId, { q: suggested, size: 50 }, { enabled: suggested !== '', live: false });
  const row = picked ?? named.data?.data.find((s) => s.name === name) ?? null;
  const targetId = name === source.name ? source.id : ids.loaded ? targetIdOf(row, name, ids.subscription) : undefined;

  return (
    <SendMessage
      clusterId={clusterId}
      subscriptionName={name || source.name}
      targetId={targetId}
      node={target.node}
      title={TITLE}
      draft={draft?.values}
      waiting={waiting}
      mayProceed={() => {
        if (name) return true;
        setError('Name the subscription to send to.');
        return false;
      }}
      lead={
        <>
          <Stays target={target} what="message" />
          <Missing missing={draft?.missing ?? []} />
          <DestinationPicker
            clusterId={clusterId}
            pick="subscription"
            label="Send to"
            permission="message:send"
            value={typed ?? suggested}
            onChange={(next) => {
              setTyped(next);
              setError(undefined);
            }}
            onPick={setPicked}
            error={error}
          />
        </>
      }
      opened={opened}
      onClose={onClose}
    />
  );
}

/** One record of a topic, opened in the produce form as it was, to go to its first topic or any other. */
export function ProduceAgain({ clusterId, target, opened, onClose }: Props) {
  const ids = useRoleIds(clusterId);
  const { original, waiting } = useOriginal(clusterId, target);
  const draft = useMemo(() => (original ? produceDraftOf(original) : undefined), [original]);
  const { subscription } = useSubscription(clusterId, target.subscription.id);
  const own = subscription?.destination ? nameOf(subscription.destination) : '';
  const [typed, setTyped] = useState<string>();
  const topic = (typed ?? draft?.origin ?? own).trim();

  return (
    <ProduceRecord
      clusterId={clusterId}
      subscriptionName={subscriptionRef(target.subscription)}
      topicId={topic && ids.loaded ? ids.destination(topic) : undefined}
      title={TITLE}
      draft={draft?.values}
      waiting={waiting}
      lead={
        <>
          <Stays target={target} what="record" />
          <Missing missing={draft?.missing ?? []} />
          <DestinationPicker
            clusterId={clusterId}
            label="Topic"
            permission="message:produce"
            value={typed ?? draft?.origin ?? own}
            onChange={setTyped}
          />
        </>
      }
      opened={opened}
      onClose={onClose}
    />
  );
}
