import { useEffect, useState } from 'react';
import { changesWords } from './featureEffects.ts';
import { Button, Collapse, SegmentedControl, Text, TextInput, UnstyledButton, VisuallyHidden } from '@mantine/core';
import { IconChevronDown, IconChevronRight } from '@tabler/icons-react';
import { useNavigate, useSearch } from '@tanstack/react-router';

import { NotRefreshed } from '../../kernel/api/NotRefreshed.tsx';
import { unreadable } from '../../kernel/api/unreadable.ts';
import { useCan } from '../../kernel/auth/useCan.ts';
import { FEATURE } from '../../kernel/clusterFeatureIds.ts';
import { NAV_GROUPS } from '../../kernel/nav/groups.ts';
import type { FeatureEntry } from '../../kernel/shell/useClusterFeature.ts';
import { timesInWords } from '../../kernel/time/time.ts';
import { useDisplayZone } from '../../kernel/time/timezone.ts';
import { whenWords } from '../../kernel/time/whenWords.ts';
import { EmptyState } from '../../ui/EmptyState.tsx';
import { ICON } from '../../ui/icons.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { ErrorState } from '../../ui/ErrorState.tsx';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { PermissionGate } from '../../ui/PermissionGate.tsx';
import { RemedyBlock } from '../../ui/RemedyBlock.tsx';
import { SectionDescription } from '../../ui/Section.tsx';
import { Toolbar } from '../../ui/Toolbar.tsx';
import { permissionGate } from '../../ui/permissionGate.ts';
import { useCheckFeatures, useCluster } from './api.ts';
import { expandable, isGap, partlyReported, remedyTitle, stateWord, type StateWord } from './supportedFeatures.ts';
import classes from './SupportedFeatures.module.css';

type Search = { filter?: string; q?: string; feature?: string };

/** The cluster's metadata mode as a fact, for a Kafka cluster. */

/**
 * A remedy that says again what the reason above it says is only its snippet.
 */
function unrepeated({ remedy, reason }: FeatureEntry): FeatureEntry['remedy'] {
  return remedy?.snippet && remedy.text === reason ? { ...remedy, text: '' } : remedy;
}

/**
 * A remedy that names only its cause (the driver says a release is missing but not which) has nothing to show under
 * "How to turn it on": the reason above it already says what is missing. A cause of mode is worded by the block itself.
 */
function givesNothingToDo(remedy: FeatureEntry['remedy'] | null | undefined, redacted: boolean): boolean {
  return remedy != null && !redacted && remedy.cause !== 'mode' && !remedy.text && !remedy.snippet;
}

function modeWords(mode: string | null | undefined): string {
  if (mode === 'KRaft') return 'This cluster runs in KRaft mode.';
  if (mode === 'ZooKeeper') return 'This cluster runs in ZooKeeper mode. Rahdar reaches it through its brokers only.';
  return "The cluster's mode is not known.";
}

const rowId = (id: string) => `feature-${id}`;

/** One feature: its state word, and, when there is more to say, its reason, its nodes and how to turn it on. */
function FeatureRow({
  entry,
  word: given,
  open,
  highlight,
  redacted,
  onToggle,
}: Readonly<{
  entry: FeatureEntry;
  /** The state word, when the group says it better than the state does. */
  word?: StateWord;
  open: boolean;
  highlight: boolean;
  redacted: boolean;
  onToggle: () => void;
}>) {
  const word = given ?? stateWord(entry);
  const more = expandable(entry);
  const partly = partlyReported(entry);
  return (
    <li className={classes.item} data-highlight={highlight || undefined}>
      <button
        type="button"
        id={rowId(entry.id)}
        className={classes.row}
        data-expandable={more || undefined}
        aria-expanded={more ? open : undefined}
        aria-controls={more ? `${rowId(entry.id)}-detail` : undefined}
        disabled={!more}
        onClick={() => more && onToggle()}
      >
        <span className={classes.label}>
          {entry.label}
          {entry.access === 'WRITE' ? <span className={classes.changes}> · {changesWords(entry.id)}</span> : null}
        </span>
        <span className={classes.status} data-tone={word.tone}>
          {word.text}
          {/* Its room is kept in every row, so the words end on one line down the list. */}
          <span className={classes.more}>
            {more ? <IconChevronDown className={classes.chevron} aria-hidden /> : null}
          </span>
        </span>
      </button>
      {more ? (
        <Collapse expanded={open}>
          <div className={classes.detail} id={`${rowId(entry.id)}-detail`}>
            {entry.reason ? <Text size="sm">{entry.reason}</Text> : null}
            {entry.nodes.length > 0 && !redacted ? (
              <ul aria-label="Each node's release">
                {entry.nodes.map((n) => (
                  <li key={n.nodeId}>
                    {n.name}: {n.version ?? 'release not reported'} ·{' '}
                    {n.unknown ? 'not known' : n.supported ? 'has it' : 'needs the upgrade'}
                  </li>
                ))}
              </ul>
            ) : null}
            {entry.state !== 'AVAILABLE' &&
            entry.state !== 'NOT_APPLICABLE' &&
            !givesNothingToDo(entry.remedy, redacted) ? (
              <>
                <div className={classes.remedyTitle}>{remedyTitle(entry)}</div>
                <RemedyBlock remedy={unrepeated(entry)} redacted={redacted} />
              </>
            ) : null}
            {partly && !entry.reason ? <Text size="sm">Some nodes do not report this yet.</Text> : null}
          </div>
        </Collapse>
      ) : null}
    </li>
  );
}

/**
 * Settings section: every feature of this cluster's system, grouped as the sidebar is, with its state, why, and how to
 * turn on what is off (ADR-0258). A feature the cluster cannot do is not shown anywhere else; this is the one place it is
 * explained. A link to one feature (`?tab=supported-features&feature=<id>`) opens it and scrolls to it.
 */
export function SupportedFeatures({ clusterId }: Readonly<{ clusterId: string }>) {
  // The times below are in the display zone, and repaint when it changes.
  useDisplayZone();
  const cluster = useCluster(clusterId);
  const search = useSearch({ strict: false }) as Search;
  const navigate = useNavigate();
  const [open, setOpen] = useState<Set<string>>(new Set(search.feature ? [search.feature] : []));
  const [highlighted, setHighlighted] = useState<string | null>(null);
  const [systemOpen, setSystemOpen] = useState(false);

  const filter = search.filter === 'unavailable' ? 'unavailable' : 'all';
  const q = search.q ?? '';
  const check = useCheckFeatures(clusterId);
  const { can, loading: grantsLoading } = useCan();
  const checkGate = permissionGate(can('cluster:write', clusterId), 'Change the connection', {
    loading: grantsLoading,
  });
  const setParam = (patch: Partial<Search>) =>
    void navigate({ to: '.', search: (prev: Record<string, unknown>) => ({ ...prev, ...patch }), replace: true });

  const features = cluster.data?.features;
  const target = search.feature;

  // A link to one feature opens it, brings it into view and says which it is; it never moves the page for a filter.
  useEffect(() => {
    if (!target || !features) return;
    setOpen((prev) => (prev.has(target) ? prev : new Set(prev).add(target)));
    const el = document.getElementById(rowId(target));
    if (!el) return;
    const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    el.scrollIntoView({ block: 'center', behavior: reduced ? 'auto' : 'smooth' });
    el.focus({ preventScroll: true });
    setHighlighted(target);
    const timer = window.setTimeout(() => setHighlighted(null), 1200);
    return () => window.clearTimeout(timer);
  }, [target, features !== undefined]); // oxlint-disable-line react-hooks/exhaustive-deps

  if (unreadable(cluster)) return <ErrorState error={cluster.error} onRetry={() => void cluster.refetch()} />;
  if (!features || !cluster.data) return <LoadingState label="Loading what this cluster can do" blockSize="24rem" />;

  const wanted = q.trim().toLowerCase();
  const keeps = (e: FeatureEntry) =>
    e.id === target ||
    ((filter === 'all' || isGap(e)) &&
      (wanted === '' || e.label.toLowerCase().includes(wanted) || e.reason.toLowerCase().includes(wanted)));
  // A feature the cluster's mode lacks is told apart by the driver's cause; it is the operator's mode, not another
  // system's, so it has its own group. Every other not-applicable feature belongs to another kind of cluster.
  const modeLacks = (e: FeatureEntry) => e.state === 'NOT_APPLICABLE' && e.remedy?.cause === 'mode';
  const ofSystem = features.entries.filter((e) => e.state !== 'NOT_APPLICABLE');
  const lacked = features.entries.filter(modeLacks);
  const elsewhere = features.entries.filter((e) => e.state === 'NOT_APPLICABLE' && !modeLacks(e));
  // The rows of the mode group are not gaps an operator can close, so "Not available" never lists them.
  const modeShown = filter === 'all' ? lacked.filter(keeps) : [];
  const modeName = features.mode ?? 'this';
  const shown = ofSystem.filter(keeps);
  const toggle = (id: string) =>
    setOpen((prev) => {
      const next = new Set(prev);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  const system = cluster.data.system.name;
  const modeGroup =
    modeShown.length > 0 ? (
      <section className={classes.group} aria-label={`Not in ${modeName} mode`}>
        <h3 className={classes.groupTitle}>{`Not in ${modeName} mode`}</h3>
        <Text size="sm" c="dimmed">
          {features.mode === 'ZooKeeper'
            ? 'This cluster runs in ZooKeeper mode. These features exist only on KRaft clusters, so they are not offered here.'
            : "These features do not exist in this cluster's mode, so they are not offered here."}
        </Text>
        <ul className={classes.list}>
          {modeShown.map((e) => (
            <FeatureRow
              key={e.id}
              entry={e}
              word={{ text: 'Not in this mode' }}
              open={open.has(e.id)}
              highlight={highlighted === e.id}
              redacted={features.redacted}
              onToggle={() => toggle(e.id)}
            />
          ))}
        </ul>
      </section>
    ) : null;

  const mode = features.entries.some((e) => e.id === FEATURE.kafkaQuorum && e.state !== 'NOT_APPLICABLE')
    ? modeWords(features.mode)
    : null;

  const assessedAt = features.assessedAt ?? null;
  // Until a later assessment replaces the one the check was answered with.
  const unanswered = check.isSuccess && !check.data.answered && (check.data.features.assessedAt ?? null) === assessedAt;
  let checked = '';
  if (check.isPending) checked = 'Reading the brokers…';
  else if (unanswered) checked = 'Nothing was checked';
  else if (check.isSuccess && check.data.answered) checked = 'Checked';

  let body;
  if (shown.length > 0) {
    body = NAV_GROUPS.map((group) => {
      const items = shown.filter((e) => e.group === group.id);
      if (items.length === 0) return null;
      return (
        <section key={group.id} className={classes.group} aria-label={group.label}>
          <h3 className={classes.groupTitle}>{group.label}</h3>
          <ul className={classes.list}>
            {items.map((e) => (
              <FeatureRow
                key={e.id}
                entry={e}
                open={open.has(e.id)}
                highlight={highlighted === e.id}
                redacted={features.redacted}
                onToggle={() => toggle(e.id)}
              />
            ))}
          </ul>
        </section>
      );
    });
  } else if (filter === 'unavailable' && wanted === '') {
    body = (
      <EmptyState
        kind="empty"
        title="Everything is available"
        description={`Every feature ${system} offers is available on this cluster.`}
      />
    );
  } else {
    body = (
      <EmptyState
        kind="filtered"
        title="No feature matches"
        onClearFilters={() => setParam({ filter: undefined, q: undefined })}
      />
    );
  }

  return (
    <>
      <SectionDescription>What this cluster offers, what it does not, and why.</SectionDescription>
      {mode ? <Text size="sm">{mode}</Text> : null}
      {features.pending ? (
        <Notice tone="info" title="Rahdar is checking this cluster">
          Features show as unknown until it has finished.
        </Notice>
      ) : null}
      {unanswered ? (
        <Notice tone="warning" title="The brokers did not answer, so nothing was checked">
          {assessedAt ? `This list is as of ${whenWords(assessedAt) ?? timesInWords(assessedAt)}. ` : ''}
          Check again once they can be reached.
        </Notice>
      ) : null}
      {features.stale && features.assessedAt && !unanswered ? (
        <Notice tone="warning" title="This list is from the last time Rahdar reached the cluster">
          As of {whenWords(features.assessedAt) ?? timesInWords(features.assessedAt)}.
        </Notice>
      ) : null}
      {features.redacted ? (
        <Notice tone="info" title="Some details are withheld">
          Hosts, releases and configuration snippets are shown to people who can edit this cluster's connection.
        </Notice>
      ) : null}
      <NotRefreshed query={cluster} />
      <Toolbar
        label="Feature filters"
        start={
          <>
            <SegmentedControl
              aria-label="Show"
              value={filter}
              onChange={(v) => setParam({ filter: v === 'unavailable' ? 'unavailable' : undefined })}
              data={[
                { value: 'all', label: 'All' },
                { value: 'unavailable', label: 'Not available' },
              ]}
            />
            <TextInput
              label="Filter features"
              w="15rem"
              value={q}
              onChange={(e) => setParam({ q: e.currentTarget.value || undefined })}
            />
          </>
        }
        end={
          <>
            <Text size="xs" c="dimmed">
              {assessedAt ? `Assessed ${whenWords(assessedAt) ?? timesInWords(assessedAt)}` : null}
            </Text>
            {/* Only what a check someone asked for came to: the line beside it is rewritten by every assessment. */}
            <VisuallyHidden role="status">{checked}</VisuallyHidden>
            <PermissionGate verdict={checkGate} what="checking this cluster again">
              <Button
                size="xs"
                variant="default"
                disabled={checkGate.kind === 'blocked'}
                loading={check.isPending}
                onClick={() => check.mutate()}
              >
                Check again
              </Button>
            </PermissionGate>
          </>
        }
      />
      {check.isError ? (
        <Notice tone="danger" title="The cluster was not checked">
          {check.error.message} Try again.
        </Notice>
      ) : null}
      {body}
      {modeGroup}
      {elsewhere.length > 0 ? (
        <div className={classes.closing}>
          {/* An inline action on the rows' start edge, read as the page's other disclosures read. */}
          <UnstyledButton
            className={`${linkClasses.link} ${classes.toggle}`}
            aria-expanded={systemOpen}
            onClick={() => setSystemOpen((v) => !v)}
          >
            <IconChevronRight size={ICON.sm} aria-hidden className={classes.toggleChevron} />
            Not on this cluster · {elsewhere.length} features {system} does not have
          </UnstyledButton>
          <Collapse expanded={systemOpen}>
            <ul className={classes.list}>
              {elsewhere.map((e) => (
                <li key={e.id} className={classes.item}>
                  <div className={classes.row}>
                    <span className={classes.label}>{e.label}</span>
                    <span className={classes.status}>{e.reason}</span>
                  </div>
                </li>
              ))}
            </ul>
          </Collapse>
        </div>
      ) : null}
    </>
  );
}
