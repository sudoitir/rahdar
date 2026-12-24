import { Button, Group, Progress, Stack, Text } from '@mantine/core';

import { branding } from '../../branding.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { ConfirmDialog } from '../../ui/ConfirmDialog.tsx';
import { formatNumber } from '../../ui/number.ts';
import { Section } from '../../ui/Section.tsx';
import { Obstacles } from './ApprovalsAfter.tsx';
import { bytes } from './drawerColumns.tsx';
import { AuditMoves, AlertsLink } from './AuditAfter.tsx';
import { useGiveUpHandOver, useHandOver, useStartHandOver, type AuditOutlook } from './api.ts';

const NEEDED = ['audit:chain', 'audit:forward', 'audit:hold'];

/** That the copy is behind is no trouble, and the section says how far it is. */
const inTheWay = (outlook: AuditOutlook) =>
  outlook.obstacles.filter(({ code }) => code !== 'not-copied-yet' && code !== 'not-verified-yet');

function next({ obstacles }: AuditOutlook): string {
  if (obstacles.length === 0) return ' Disable the plugin to switch.';
  return obstacles.some(({ code }) => code === 'not-verified-yet')
    ? ' They are being compared with the audit trail.'
    : '';
}

const size = (n: number | null | undefined) =>
  n == null ? 'How much space the copy takes is unknown.' : `The copy takes about ${bytes(n)} in the database.`;

/** How far the copy is. It is behind by what was recorded since, so a full bar is not promised. */
function Copied({ outlook }: Readonly<{ outlook: AuditOutlook }>) {
  const share = outlook.chainEntries > 0 ? Math.min(100, (outlook.copied / outlook.chainEntries) * 100) : 100;
  return (
    <Stack gap="xs">
      <Progress value={share} aria-label="Audit entries copied" />
      <Text size="sm">
        {formatNumber(outlook.copied)} of {formatNumber(outlook.chainEntries)} entries copied.
        {next(outlook)}
      </Text>
    </Stack>
  );
}

/** For a plugin that can hand its audit records over: starting that, how far it is, and giving it up. */
export function AuditHandOver({
  pluginId,
  title,
  asking,
  onAsk,
}: Readonly<{
  pluginId: string;
  title: string;
  /** Whether giving up is being confirmed. The drawer knows, so that one Escape closes one layer. */
  asking: boolean;
  onAsk: (asking: boolean) => void;
}>) {
  const { can } = useCan();
  useDisplayZone();
  const allowed = NEEDED.every((permission) => can(permission));
  const { data } = useHandOver(pluginId, allowed);
  const start = useStartHandOver();
  const giveUp = useGiveUpHandOver();
  if (!data) return null;
  const { outlook } = data;

  if (data.doneAt) {
    return (
      <Section title="Audit records">
        <Text size="sm">
          {branding.productName} goes on with them since {absoluteLabel(data.doneAt)}. {title} cannot be enabled again
          until its data is purged.
        </Text>
        <Text size="sm">
          Nobody is told of a failed delivery without a rule. <AlertsLink />.
        </Text>
      </Section>
    );
  }
  return (
    <Section title="Audit records">
      <Stack gap="sm">
        {outlook ? <Obstacles obstacles={inTheWay(outlook)} passedBy={false} title="In the way" /> : null}
        {data.startedAt && outlook ? <Copied outlook={outlook} /> : null}
        {data.startedAt && !outlook ? <Text size="sm">{title} is not running, so the copy waits.</Text> : null}
        {!data.startedAt && outlook ? <AuditMoves audit={outlook} /> : null}
        {data.startedAt ? null : (
          <Text size="sm">
            {outlook ? `${size(outlook.bytes)} ` : ''}
            {title} keeps running until you disable it.
          </Text>
        )}
        {start.error ? (
          <Text size="sm" role="alert">
            {start.error.message}
          </Text>
        ) : null}
        <Group>
          {data.startedAt ? (
            <Button variant="default" onClick={() => onAsk(true)}>
              Give up…
            </Button>
          ) : (
            <Button
              loading={start.isPending}
              disabled={!!outlook?.obstacles.length}
              onClick={() => start.mutate(pluginId)}
            >
              Start the hand-over
            </Button>
          )}
        </Group>
      </Stack>
      <ConfirmDialog
        opened={asking}
        onClose={() => onAsk(false)}
        title="Give up the hand-over"
        consequence={
          <Stack gap="sm">
            <Text size="sm">
              The copy is deleted. {title} goes on. Its holds stay legal holds until you release each.
            </Text>
            {giveUp.error ? (
              <Text size="sm" role="alert">
                {giveUp.error.message}
              </Text>
            ) : null}
          </Stack>
        }
        confirmLabel="Give up"
        pending={giveUp.isPending}
        onConfirm={() => giveUp.mutate(pluginId, { onSuccess: () => onAsk(false) })}
      />
    </Section>
  );
}
