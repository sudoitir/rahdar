import { useId } from 'react';
import { Button, Code, Stack, Text } from '@mantine/core';
import { IconChevronRight } from '@tabler/icons-react';
import { Link } from '@tanstack/react-router';

import { useActionHost } from '../../kernel/actions/hostContext.ts';
import { absoluteLabel } from '../../kernel/time/time.ts';
import { Ago } from '../../kernel/time/Ago.tsx';
import { useServerNow } from '../../kernel/time/time.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { DataTable } from '../../ui/table/index.ts';
import { useRevokeRisk, type SetupFindingView } from './api.ts';
import { evidenceColumns } from './evidenceColumns.ts';
import classes from './SetupReview.module.css';
import { CATEGORY_LABELS, SEVERITY_WORDS, severityTone } from './words.ts';

const REVOKE: ActionVerb = { verb: 'Revoke', past: 'Revoked', progressive: 'Revoking' };

const evidenceKey = (e: SetupFindingView['evidence'][number]) => `${e.node}|${e.key}`;

const EVIDENCE_COLUMNS = evidenceColumns();

/** Who accepted the risk and why, or that an earlier acceptance has expired. */
function AcceptanceNote({ finding: f }: Readonly<{ finding: SetupFindingView }>) {
  const accepted = f.acceptance?.active ? f.acceptance : null;
  const expired = f.acceptance && !f.acceptance.active ? f.acceptance : null;
  return (
    <>
      {accepted ? (
        <Text size="sm">
          <Text span fw="strong">
            Accepted as a known risk
          </Text>{' '}
          by {accepted.acceptedBy} on {absoluteLabel(accepted.createdAt)}
          {accepted.expiresAt ? `, until ${absoluteLabel(accepted.expiresAt)}` : ', until revoked'}: “{accepted.reason}”
        </Text>
      ) : null}
      {expired ? (
        <Text size="sm">
          <StatusBadge tone="warning">acceptance expired</StatusBadge> An acceptance by {expired.acceptedBy} expired on{' '}
          {absoluteLabel(expired.expiresAt)}; the finding is open again.
        </Text>
      ) : null}
    </>
  );
}

/** What each node reported for the finding, key by key. */
function Evidence({ finding: f }: Readonly<{ finding: SetupFindingView }>) {
  if (f.evidence.length === 0) return null;
  return (
    <DataTable
      variant="static"
      label={`Evidence for ${f.code}`}
      columns={EVIDENCE_COLUMNS}
      data={f.evidence}
      rowKey={evidenceKey}
      height={{ maxRows: f.evidence.length }}
      columnsMenu={false}
      empty={null}
    />
  );
}

/** The configuration that fixes the finding, with a copy button. */
function SnippetBlock({ finding: f }: Readonly<{ finding: SetupFindingView }>) {
  const host = useActionHost();
  if (!f.snippet) return null;
  return (
    <Stack gap="xs">
      <div className={classes.snippetHead}>
        <Text size="xs" c="dimmed">
          Configuration
        </Text>
        <Button
          size="compact-xs"
          variant="subtle"
          onClick={() => host.copy(f.snippet ?? '', 'Configuration')}
          aria-label={`Copy the configuration for ${f.code}`}
        >
          Copy
        </Button>
      </div>
      <Code block tabIndex={0} role="region" aria-label={`Configuration for ${f.code}`} className={classes.snippet}>
        {f.snippet}
      </Code>
    </Stack>
  );
}

/**
 * One finding as one row: its severity, what is wrong, where and since when. Opened, it says what it costs, what each
 * node reported, the fix to copy and the way to accept it as a known risk. The row is a disclosure button, so the
 * keyboard opens it with Enter or Space and a screen reader hears whether it is open. An accepted risk stays visible
 * with who accepted it and why.
 */
export function FindingCard({
  finding: f,
  clusterId,
  canAccept,
  onAccept,
  open,
  onToggle,
}: Readonly<{
  finding: SetupFindingView;
  clusterId: string;
  canAccept: boolean;
  onAccept: () => void;
  /** Whether the row is open; the view keeps it, so a finding that moves (accepted, revoked) stays as it was. */
  open: boolean;
  onToggle: () => void;
}>) {
  const bodyId = useId();
  const now = useServerNow(60_000);
  const revoke = useRevokeRisk(clusterId);
  const accepted = f.acceptance?.active ? f.acceptance : null;

  const revokeAcceptance = () => {
    const subject = `the acceptance of ${f.code}`;
    revoke.mutate(
      { code: f.code, subject: f.subject },
      {
        onSuccess: () => notify.succeeded({ action: REVOKE, subject }),
        onError: (e) =>
          notify.settle(e, {
            action: REVOKE,
            subject,
            cause: e.message,
            next: 'The finding is still accepted. Try again.',
          }),
      },
    );
  };

  const area = CATEGORY_LABELS[f.category] ?? f.category;
  const where = f.subject === 'cluster' ? area : `${area}, ${f.subjectLabel}`;
  return (
    <article className={classes.finding} aria-label={f.title} data-open={open || undefined}>
      <button type="button" className={classes.summary} aria-expanded={open} aria-controls={bodyId} onClick={onToggle}>
        <IconChevronRight className={classes.chevron} aria-hidden="true" />
        <span className={classes.severity}>
          <StatusBadge tone={severityTone(f.severity)}>{SEVERITY_WORDS[f.severity] ?? f.severity}</StatusBadge>
        </span>
        <span className={classes.title}>{f.title}</span>
        <span className={classes.where}>{where}</span>
        <span className={classes.seen} title={absoluteLabel(f.firstSeenAt)}>
          first seen <Ago at={f.firstSeenAt} now={now} />
        </span>
        <span className={classes.state}>
          {accepted ? <StatusBadge tone="neutral">Accepted</StatusBadge> : null}
          {f.stale ? <StatusBadge tone="neutral">Not re-checked</StatusBadge> : null}
        </span>
      </button>
      {open ? (
        <Stack gap="sm" id={bodyId} className={classes.body}>
          <div className={classes.meta}>
            {f.code}
            {f.stale ? ' · not re-checked by the last review: its node did not answer' : ''}
          </div>
          <AcceptanceNote finding={f} />

          <Text size="sm">{f.impact}</Text>

          <Evidence finding={f} />

          <Text size="sm">
            <Text span fw="strong">
              Fix:
            </Text>{' '}
            {f.recommendation}
          </Text>
          <SnippetBlock finding={f} />
          {f.caveats.length > 0 ? (
            <Stack gap="xxs">
              {f.caveats.map((c) => (
                <Text size="xs" c="dimmed" key={c}>
                  Note: {c}
                </Text>
              ))}
            </Stack>
          ) : null}

          <div className={classes.controls}>
            {f.appliable ? (
              <Link to={`/clusters/${clusterId}/artemis/configuration`} className={linkClasses.link}>
                Apply it in Broker configuration
              </Link>
            ) : null}
            {accepted ? (
              <Button
                size="compact-sm"
                variant="default"
                disabled={!canAccept}
                loading={revoke.isPending}
                onClick={revokeAcceptance}
              >
                Revoke acceptance
              </Button>
            ) : (
              <Button size="compact-sm" variant="default" disabled={!canAccept} onClick={onAccept}>
                Accept as a known risk…
              </Button>
            )}
          </div>
        </Stack>
      ) : null}
    </article>
  );
}
