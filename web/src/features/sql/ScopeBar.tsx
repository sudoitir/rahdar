import { useMemo, useRef, useState } from 'react';
import { Button, Checkbox, Popover, SegmentedControl, Text, TextInput } from '@mantine/core';
import { DateTimePicker } from '@mantine/dates';
import { IconCheck, IconChevronDown } from '@tabler/icons-react';

import { followInApp } from '../../ui/inAppNavigation.ts';
import { LoadingState } from '../../ui/LoadingState.tsx';
import { Notice } from '../../ui/Notice.tsx';
import { ICON } from '../../ui/icons.ts';
import linkClasses from '../../ui/InlineLink.module.css';
import { Toolbar } from '../../ui/Toolbar.tsx';

import { AddFilterPopover } from './AddFilterPopover.tsx';
import type { SearchClusterRef, SearchPlan } from './api.ts';
import { betweenTimePredicate, relativeTimePredicate, scopePredicate } from './queryEdits.ts';
import { writeClause } from './scopeWrite.ts';
import {
  clustersLabel,
  leftOutClusters,
  localZoneAbbreviation,
  relativeInterval,
  SYSTEM_WORD,
  timeLabel,
  unparsed,
  useSearchZone,
  type SearchZone,
  timeZoneOf,
} from './scopeLabels.ts';
import { instantOfWallClock } from '../../kernel/time/timezone.ts';
import classes from './ScopeBar.module.css';

/** What a relative preset writes (`INTERVAL '<interval>'`) and what the list says. */
const PRESETS = [
  { interval: '15 minutes', label: 'Last 15 minutes' },
  { interval: '1 hour', label: 'Last 1 hour' },
  { interval: '24 hours', label: 'Last 24 hours' },
  { interval: '7 days', label: 'Last 7 days' },
] as const;

/**
 * The scope bar of Message search (design 2.3): what will be searched, in words, from the plan, with a list to
 * change it. Every change rewrites the query text and the page plans again; nothing here keeps its own copy of
 * the scope, so the text is always the truth.
 */
export function ScopeBar({
  plan,
  query,
  clusters,
  onQueryChange,
  onShowInQuery,
}: Readonly<{
  /** The latest plan; undefined before the first answer. */
  plan: SearchPlan | undefined;
  query: string;
  /** Every cluster the viewer can see. */
  clusters: readonly SearchClusterRef[];
  onQueryChange: (next: string) => void;
  /** Selects the first `cluster` reference in the editor and focuses it. */
  onShowInQuery: () => void;
}>) {
  const [zone, setZone] = useSearchZone();
  // Text that does not parse says nothing about its clusters or time, so the bar keeps the last scope that did, dimmed
  // and out of reach; the error itself is the status line's and the editor's to say.
  const lastValid = useRef<SearchPlan | undefined>(undefined);
  if (plan && !unparsed(plan)) lastValid.current = plan;
  const stale = plan !== undefined && unparsed(plan) && lastValid.current !== undefined;
  const scoped = stale ? lastValid.current : plan;
  if (!scoped) {
    return (
      <Toolbar
        label="Search scope"
        start={
          <>
            <LoadingState variant="inline" label="Reading your clusters" inlineSize="9rem" />
            <LoadingState variant="inline" label="Reading your clusters" inlineSize="9rem" />
          </>
        }
      />
    );
  }
  const controls = (
    <>
      <ClustersPopover
        plan={scoped}
        query={query}
        clusters={clusters}
        onQueryChange={onQueryChange}
        onShowInQuery={onShowInQuery}
      />
      <TimePopover plan={scoped} query={query} zone={zone} onZone={setZone} onQueryChange={onQueryChange} />
      <AddFilterPopover plan={scoped} query={query} onQueryChange={onQueryChange} />
    </>
  );
  return (
    <Toolbar
      label="Search scope"
      start={
        stale ? (
          <div className={classes.stale} inert>
            {controls}
          </div>
        ) : (
          controls
        )
      }
    />
  );
}

function ClustersPopover({
  plan,
  query,
  clusters,
  onQueryChange,
  onShowInQuery,
}: Readonly<{
  plan: SearchPlan;
  query: string;
  clusters: readonly SearchClusterRef[];
  onQueryChange: (next: string) => void;
  onShowInQuery: () => void;
}>) {
  const [opened, setOpened] = useState(false);
  const [find, setFind] = useState('');
  const custom = plan.scope.kind === 'CUSTOM';
  const checked = useMemo(
    () => new Set(plan.scope.kind === 'LIST' ? plan.scope.searched.map((c) => c.id) : []),
    [plan.scope],
  );
  const unreadable = useMemo(() => new Map(plan.scope.notReadable.map((c) => [c.id, c])), [plan.scope]);
  const leftOut = leftOutClusters(plan, clusters);
  const [broken, setBroken] = useState(false);

  const visible = useMemo(() => {
    const q = find.trim().toLowerCase();
    return clusters.filter(
      (c) => !q || c.name.toLowerCase().includes(q) || (c.environment ?? '').toLowerCase().includes(q),
    );
  }, [clusters, find]);
  const groups = useMemo(() => {
    const byEnvironment = new Map<string, SearchClusterRef[]>();
    for (const c of visible) {
      const key = c.environment ?? 'No environment';
      byEnvironment.set(key, [...(byEnvironment.get(key) ?? []), c]);
    }
    return [...byEnvironment.entries()];
  }, [visible]);

  const write = (predicate: string | null) => {
    const next = writeClause(query, plan, plan.scope.clause, predicate);
    setBroken(next === null);
    if (next !== null) onQueryChange(next);
  };
  const toggle = (cluster: SearchClusterRef, on: boolean) => {
    const current = plan.scope.kind === 'LIST' ? plan.scope.searched.map((c) => c.name) : [];
    const names = on ? [...current, cluster.name] : current.filter((n) => n !== cluster.name);
    write(names.length === 0 ? null : scopePredicate(names));
  };

  return (
    <Popover width="22rem" opened={opened} onChange={setOpened} position="bottom-start" trapFocus returnFocus>
      <Popover.Target>
        <Button
          variant="default"
          size="sm"
          className={classes.trigger}
          aria-haspopup="dialog"
          aria-expanded={opened}
          rightSection={<IconChevronDown size={ICON.sm} aria-hidden="true" className={classes.chevron} />}
          onClick={() => setOpened((o) => !o)}
        >
          Clusters: {clustersLabel(plan)}
        </Button>
      </Popover.Target>
      <Popover.Dropdown className={classes.clusters} aria-label="Clusters to search">
        {custom ? (
          <Notice
            tone="neutral"
            title="Set in the query"
            action={
              <Button
                variant="subtle"
                size="compact-sm"
                onClick={() => {
                  setOpened(false);
                  onShowInQuery();
                }}
              >
                Show in query
              </Button>
            }
          >
            The query sets its clusters in a way this list cannot edit. Edit the cluster clause in the query.
          </Notice>
        ) : (
          <div className={classes.body}>
            <TextInput
              aria-label="Find a cluster"
              placeholder="Name or environment"
              value={find}
              onChange={(e) => setFind(e.currentTarget.value)}
              data-autofocus
            />
            {broken ? (
              <Text size="xs" role="alert">
                Fix the error in the query to change its clusters here.
              </Text>
            ) : null}
            <ul className={classes.list}>
              <li className={classes.row}>
                <Checkbox
                  label={unreadable.size > 0 ? 'All readable clusters' : 'All clusters'}
                  checked={plan.scope.kind === 'ALL'}
                  onChange={() => write(null)}
                />
              </li>
              {groups.map(([environment, members]) => (
                <li key={environment} aria-label={environment}>
                  <div className={classes.heading}>{environment}</div>
                  <ul className={classes.list}>
                    {members.map((c) => {
                      const blocked = unreadable.has(c.id);
                      return (
                        <li key={c.id} className={classes.row}>
                          <Checkbox
                            label={c.name}
                            checked={checked.has(c.id)}
                            disabled={blocked}
                            aria-describedby={blocked ? `scope-reason-${c.id}` : undefined}
                            onChange={(e) => toggle(c, e.currentTarget.checked)}
                          />
                          <span className={classes.system}>{SYSTEM_WORD[c.system]}</span>
                          {blocked ? (
                            <span id={`scope-reason-${c.id}`} className={classes.reason}>
                              Needs message:read on {c.name}
                            </span>
                          ) : null}
                        </li>
                      );
                    })}
                  </ul>
                </li>
              ))}
            </ul>
            {plan.scope.leftOut > 0 ? (
              <div className={classes.footer}>
                <span>
                  {plan.scope.leftOut} left out: {plan.scope.leftOut === 1 ? 'it cannot' : 'they cannot'} browse or
                  capture.
                </span>
                {leftOut.length > 0 ? (
                  <ul>
                    {leftOut.map((c) => (
                      <li key={c.id}>
                        <a
                          href={`/clusters/${encodeURIComponent(c.id)}/settings?tab=supported-features`}
                          className={linkClasses.link}
                          onClick={(e) =>
                            followInApp(e, `/clusters/${encodeURIComponent(c.id)}/settings?tab=supported-features`)
                          }
                        >
                          Why {c.name}
                        </a>
                      </li>
                    ))}
                  </ul>
                ) : null}
              </div>
            ) : null}
          </div>
        )}
      </Popover.Dropdown>
    </Popover>
  );
}

/** A picker's `YYYY-MM-DD HH:mm:ss` wall-clock text, read in the chosen zone. */
function instantOf(wallClock: string, zone: SearchZone): Date {
  return instantOfWallClock(wallClock, timeZoneOf(zone)) ?? new Date(Number.NaN);
}

function TimePopover({
  plan,
  query,
  zone,
  onZone,
  onQueryChange,
}: Readonly<{
  plan: SearchPlan;
  query: string;
  zone: SearchZone;
  onZone: (zone: SearchZone) => void;
  onQueryChange: (next: string) => void;
}>) {
  const [opened, setOpened] = useState(false);
  const [from, setFrom] = useState<string | null>(null);
  const [to, setTo] = useState<string | null>(null);
  const [broken, setBroken] = useState(false);
  const local = localZoneAbbreviation();
  const custom = plan.time.kind === 'CUSTOM';

  const write = (predicate: string | null) => {
    const next = writeClause(query, plan, plan.time.clause, predicate);
    setBroken(next === null);
    if (next !== null) {
      onQueryChange(next);
      setOpened(false);
    }
  };
  const pickBetween = (start: string | null, end: string | null) => {
    setFrom(start);
    setTo(end);
  };
  const between = from && to ? { start: instantOf(from, zone), end: instantOf(to, zone) } : null;
  const backwards = between ? between.end <= between.start : false;

  return (
    <Popover width="20rem" opened={opened} onChange={setOpened} position="bottom-start" trapFocus returnFocus>
      <Popover.Target>
        <Button
          variant="default"
          size="sm"
          className={classes.trigger}
          aria-haspopup="dialog"
          aria-expanded={opened}
          rightSection={<IconChevronDown size={ICON.sm} aria-hidden="true" className={classes.chevron} />}
          onClick={() => setOpened((o) => !o)}
        >
          Time: {timeLabel(plan, zone)}
        </Button>
      </Popover.Target>
      <Popover.Dropdown className={classes.time} aria-label="Time window">
        <div className={classes.body}>
          {custom ? (
            <Notice tone="neutral" title="Set in the query">
              The query sets its time in a way this list cannot edit. Edit the time clause in the query.
            </Notice>
          ) : null}
          {broken ? (
            <Text size="xs" role="alert">
              Fix the error in the query to change its time here.
            </Text>
          ) : null}
          <div className={classes.presets}>
            {PRESETS.map((p) => (
              <button
                key={p.interval}
                type="button"
                className={classes.preset}
                aria-current={plan.time.kind === 'RELATIVE' && relativeInterval(plan.time.relative) === p.interval}
                onClick={() => write(relativeTimePredicate(p.interval))}
              >
                {p.label}
                <IconCheck size={ICON.sm} aria-hidden="true" className={classes.check} />
              </button>
            ))}
            <button
              type="button"
              className={classes.preset}
              aria-current={plan.time.kind === 'NONE'}
              onClick={() => write(null)}
            >
              Any time
              <IconCheck size={ICON.sm} aria-hidden="true" className={classes.check} />
            </button>
          </div>
          <div className={classes.between}>
            <DateTimePicker
              label="From"
              placeholder="DD MMM HH:mm"
              value={from}
              onChange={(v) => pickBetween(v, to)}
              clearable
              valueFormat="DD MMM HH:mm"
            />
            <DateTimePicker
              label="To"
              placeholder="DD MMM HH:mm"
              value={to}
              onChange={(v) => pickBetween(from, v)}
              clearable
              valueFormat="DD MMM HH:mm"
            />
          </div>
          {backwards ? (
            <Text size="xs" role="alert">
              The end must come after the start.
            </Text>
          ) : null}
          {between ? null : (
            <Text size="sm" c="dimmed">
              {from || to
                ? 'Enter both a start and an end to search between.'
                : 'Enter a start and an end to search between.'}
            </Text>
          )}
          <Button
            variant="default"
            size="compact-sm"
            disabled={!between || backwards}
            onClick={() => between && write(betweenTimePredicate(between.start, between.end))}
          >
            Search between
          </Button>
          <SegmentedControl
            size="xs"
            fullWidth
            className={classes.zone}
            aria-label="Time zone"
            value={zone}
            onChange={(v) => onZone(v === 'local' ? 'local' : 'utc')}
            data={[
              { value: 'utc', label: 'UTC' },
              { value: 'local', label: `Local (${local})` },
            ]}
          />
          <p className={classes.note}>
            Searches the record time on Kafka (CreateTime or LogAppendTime), the JMS timestamp on Artemis and ActiveMQ,
            the stream time on RabbitMQ.
          </p>
        </div>
      </Popover.Dropdown>
    </Popover>
  );
}
