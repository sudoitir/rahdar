import { useRef, type ReactNode } from 'react';
import { ActionIcon, Button, Kbd, Menu, Tooltip } from '@mantine/core';
import { IconChevronDown, IconInfoCircle, IconLink, IconPlayerPlay, IconPlayerStop } from '@tabler/icons-react';

import { ICON } from '../../ui/icons.ts';
import { notify, type ActionVerb } from '../../ui/notify.ts';
import { StatusBadge } from '../../ui/StatusBadge.tsx';

import type { SearchFix, SearchMark, SearchPlan } from './api.ts';
import { columnOf } from './queryEdits.ts';
import classes from './ActionLine.module.css';

const COPY: ActionVerb = { verb: 'Copy', past: 'Copied', progressive: 'Copying' };

/** The platform's modifier as the keyboard hints write it. */
const MOD = typeof navigator !== 'undefined' && /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘' : 'Ctrl';

const RUN_BLOCKED: Record<'INVALID' | 'OVER_BUDGET', string> = {
  INVALID: 'Fix the error first',
  OVER_BUDGET: 'Narrow the query first',
};

const number = new Intl.NumberFormat('en-US');

function firstError(plan: SearchPlan): SearchMark | undefined {
  return plan.marks.find((m) => m.severity === 'error');
}

function FixButtons({
  fixes,
  onFix,
  limit,
}: Readonly<{ fixes: SearchFix[]; onFix: (fix: SearchFix) => void; limit: number }>) {
  return fixes.slice(0, limit).map((fix) => (
    <Button key={fix.label} variant="subtle" size="compact-sm" onClick={() => onFix(fix)}>
      {fix.label}
    </Button>
  ));
}

/** The cost slot: one line that says what the query would read, or why it cannot run. Never a bare 0. */
function CostSlot({
  id,
  plan,
  query,
  planning,
  onFix,
}: Readonly<{
  id?: string;
  plan: SearchPlan | undefined;
  query: string;
  planning: boolean;
  onFix: (fix: SearchFix) => void;
}>) {
  let body;
  if (!plan) {
    body = <span className={classes.figure}>Write a query to see what it would search.</span>;
  } else if (plan.verdict === 'INVALID') {
    const mark = firstError(plan);
    body = (
      <>
        <StatusBadge tone="danger">Error</StatusBadge>
        <span className={classes.figure}>
          {mark
            ? `${mark.message}${mark.range ? ` at column ${columnOf(query, mark.range.from)}` : ''}`
            : 'The query cannot be run.'}
        </span>
        {mark ? <FixButtons fixes={mark.fixes} onFix={onFix} limit={1} /> : null}
      </>
    );
  } else if (plan.verdict === 'OVER_BUDGET') {
    const { estimate, budget } = plan;
    body = (
      <>
        <StatusBadge tone="warning">Over budget</StatusBadge>
        <span className={classes.figure}>
          {estimate.messages === null
            ? `Estimate unavailable: ${estimate.unavailableReason ?? 'a cluster did not report its size'}`
            : `≈ ${number.format(estimate.messages)} of ${number.format(budget.costCeiling)} messages`}
        </span>
        <FixButtons fixes={plan.fixes} onFix={onFix} limit={2} />
      </>
    );
  } else if (plan.estimate.messages === null) {
    body = (
      <span className={classes.figure}>
        Estimate unavailable: {plan.estimate.unavailableReason ?? 'a cluster did not report its size'}
      </span>
    );
  } else {
    const index = plan.clusters.flatMap((c) => c.targets).filter((t) => t.source === 'INDEX').length;
    const { clusters, targets } = plan.estimate;
    body = (
      <span className={classes.figure}>
        ≈ {number.format(plan.estimate.messages)} messages in {clusters} cluster{clusters === 1 ? '' : 's'}
        {index > 0 ? ` · ${index} of ${targets} target${targets === 1 ? '' : 's'} from the index` : ''}
      </span>
    );
  }
  return (
    <div id={id} className={classes.cost} data-planning={planning} aria-live="polite" aria-atomic="true">
      {body}
    </div>
  );
}

/**
 * The action line of Message search (design 2.4): the cost of the query on the start side; Copy link, Save and
 * Run on the end side. While a search runs, Run becomes Stop at the same width. Run is disabled only for an
 * invalid or over-budget query, and the reason is reachable from the keyboard.
 */
export function ActionLine({
  id,
  lead,
  plan,
  query,
  planning = false,
  running,
  link,
  onRun,
  onTail,
  onStop,
  onSave,
  saveWrap,
  onFix,
}: Readonly<{
  /** The element id the editor's `aria-describedby` points at. */
  id?: string;
  /** Replaces the cost slot on the start side: the folded editor's line. */
  lead?: ReactNode;
  plan: SearchPlan | undefined;
  query: string;
  /** A newer plan is being read; the previous words stay, dimmed. */
  planning?: boolean;
  running: boolean;
  /** The address that opens this query without running it. */
  link: () => string;
  onRun: () => void;
  onTail: () => void;
  onStop: () => void;
  onSave: () => void;
  /** Wraps the Save button, so a popover can anchor to it. */
  saveWrap?: (button: ReactNode) => ReactNode;
  /** Applies a fix's edits to the query text. */
  onFix: (fix: SearchFix) => void;
}>) {
  const blocked = plan && plan.verdict !== 'OK' ? RUN_BLOCKED[plan.verdict] : null;
  const tail = plan?.tail;
  const reasonId = useRef(`${id ?? 'action-line'}-run-reason`).current;

  const copy = async () => {
    try {
      await navigator.clipboard.writeText(link());
      notify.succeeded({ action: COPY, subject: 'the link. It opens the query without running it' });
    } catch {
      notify.failed({
        action: COPY,
        subject: 'the link',
        cause: 'The browser refused access to the clipboard.',
        next: 'Copy the address from the address bar instead.',
      });
    }
  };

  return (
    <div className={classes.line}>
      {lead ?? <CostSlot id={id} plan={plan} query={query} planning={planning} onFix={onFix} />}
      <div className={classes.actions}>
        <Button
          variant="subtle"
          size="sm"
          leftSection={<IconLink size={ICON.sm} aria-hidden="true" />}
          onClick={() => void copy()}
        >
          Copy link
        </Button>
        {(saveWrap ?? ((button: ReactNode) => button))(
          <Button variant="default" size="sm" onClick={onSave}>
            Save
          </Button>,
        )}
        {running ? (
          <Button
            variant="default"
            size="sm"
            className={classes.primary}
            leftSection={<IconPlayerStop size={ICON.sm} aria-hidden="true" />}
            onClick={onStop}
          >
            Stop
            <Kbd size="xs" className={classes.kbd}>
              {MOD}+.
            </Kbd>
          </Button>
        ) : (
          <>
            {blocked ? (
              <Tooltip label={blocked}>
                <ActionIcon variant="subtle" size="sm" aria-label={`Run is unavailable: ${blocked}`} id={reasonId}>
                  <IconInfoCircle size={ICON.sm} aria-hidden="true" />
                </ActionIcon>
              </Tooltip>
            ) : null}
            <Button.Group>
              <Button
                size="sm"
                className={classes.primary}
                disabled={blocked !== null}
                aria-describedby={blocked ? reasonId : undefined}
                leftSection={<IconPlayerPlay size={ICON.sm} aria-hidden="true" />}
                onClick={onRun}
              >
                Run
              </Button>
              <Menu position="bottom-end" withinPortal>
                <Menu.Target>
                  <Button
                    size="sm"
                    className={classes.menu}
                    px="xs"
                    aria-label="More ways to run"
                    disabled={blocked !== null}
                  >
                    <IconChevronDown size={ICON.sm} aria-hidden="true" />
                  </Button>
                </Menu.Target>
                <Menu.Dropdown>
                  <Menu.Item onClick={onRun}>
                    Run
                    <Kbd size="xs" className={classes.kbd}>
                      {MOD}+Enter
                    </Kbd>
                  </Menu.Item>
                  <Menu.Item disabled={tail ? !tail.allowed : false} onClick={onTail}>
                    Tail
                    <Kbd size="xs" className={classes.kbd}>
                      {MOD}+Shift+Enter
                    </Kbd>
                  </Menu.Item>
                  {tail && !tail.allowed ? (
                    <>
                      {tail.reason ? <div className={classes.reason}>{tail.reason}</div> : null}
                      {tail.fix ? <FixItem fix={tail.fix} onFix={onFix} /> : null}
                    </>
                  ) : null}
                </Menu.Dropdown>
              </Menu>
            </Button.Group>
          </>
        )}
      </div>
    </div>
  );
}

function FixItem({ fix, onFix }: Readonly<{ fix: SearchFix; onFix: (fix: SearchFix) => void }>) {
  return <Menu.Item onClick={() => onFix(fix)}>{fix.label}</Menu.Item>;
}
