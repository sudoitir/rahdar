import { useContext, useEffect, useId, useRef, type MouseEvent, type ReactNode } from 'react';
import { Menu } from '@mantine/core';

import { ActionCollectorContext, type CollectAction } from './actionCollector.ts';
import type { GateVerdict } from './permissionGate.ts';
import classes from './ActionMenu.module.css';

type Blocked = Extract<GateVerdict, { kind: 'blocked' }>;

/** The first sentence of a reason: what fits under a menu label. The full text is one activation away. */
function firstSentence(text: string): string {
  const end = text.search(/\.\s/);
  return end > 0 ? text.slice(0, end + 1) : text;
}

/** What sits under the label: why it is blocked, or that it is not proven yet, or nothing. */
function hintFor(verdict: GateVerdict): string | null {
  if (verdict.kind === 'blocked') return firstSentence(verdict.reason);
  if (!verdict.uncertain) return null;
  return verdict.note ?? 'Not yet proven on this connection; the first attempt settles it.';
}

export interface ActionMenuItemProps {
  label: string;
  icon?: ReactNode;
  verdict?: GateVerdict;
  /** `danger` for an action that destroys something; the word still carries it. */
  tone?: 'danger';
  href?: string;
  onSelect: () => void;
  onExplain?: (verdict: Blocked) => void;
}

/**
 * One item of a row's action menu (ADR-0107).
 *
 * <p>An item the operator may not use is never removed and never `disabled`: Mantine skips disabled
 * items in keyboard navigation, which would leave a keyboard user no way to learn why. It is
 * `aria-disabled`, states the first sentence of its reason, and activating it hands the full reason
 * (with its `broker.xml`) to `onExplain`.
 *
 * <p>A navigation item takes `href`, so it can be opened in a new tab; a plain activation still goes
 * through `onSelect`, which navigates inside the app.
 */
export function ActionMenuItem(props: Readonly<ActionMenuItemProps>) {
  const collect = useContext(ActionCollectorContext);
  return collect ? <CollectedItem {...props} collect={collect} /> : <MenuItem {...props} />;
}

/** The item handed to a collector instead of drawn. */
function CollectedItem({
  label,
  icon,
  verdict = { kind: 'allowed', uncertain: false },
  tone,
  onSelect,
  onExplain,
  collect,
}: Readonly<ActionMenuItemProps & { collect: CollectAction }>) {
  const id = useId();
  const select = () => (verdict.kind === 'blocked' ? onExplain?.(verdict) : onSelect());
  const latest = useRef({ select, icon });
  useEffect(() => {
    latest.current = { select, icon };
  });
  const hint = hintFor(verdict);
  useEffect(() => {
    collect(id, { label, icon: latest.current.icon, tone, hint, select: () => latest.current.select() });
  }, [collect, id, label, tone, hint]);
  useEffect(() => () => collect(id, null), [collect, id]);
  return null;
}

function MenuItem({
  label,
  icon,
  verdict = { kind: 'allowed', uncertain: false },
  tone,
  href,
  onSelect,
  onExplain,
}: Readonly<ActionMenuItemProps>) {
  const hintId = useId();
  const blocked = verdict.kind === 'blocked';
  const hint = hintFor(verdict);

  const activate = (event: MouseEvent<HTMLElement>) => {
    if (blocked) {
      event.preventDefault();
      onExplain?.(verdict);
      return;
    }
    // A modified click on a link opens it where the operator asked; everything else stays in the app.
    if (href && (event.metaKey || event.ctrlKey || event.shiftKey || event.button === 1)) return;
    if (href) event.preventDefault();
    onSelect();
  };

  const body = (
    <>
      <span className={classes.label}>{label}</span>
      {hint ? (
        <span id={hintId} className={classes.hint}>
          {hint}
        </span>
      ) : null}
    </>
  );

  const className = `${classes.item} ${tone === 'danger' && !blocked ? classes.danger : ''}`;
  const shared = {
    className,
    leftSection: icon,
    // Set on the element, not as a prop: from Mantine 9.7.4 `Menu.Item` writes `aria-disabled` itself, from its own
    // `disabled`, after the props it is given, and `disabled` would take the item out of keyboard navigation.
    ref: (element: HTMLElement | null) => {
      if (!element) return;
      if (blocked) element.setAttribute('aria-disabled', 'true');
      else element.removeAttribute('aria-disabled');
    },
    'aria-describedby': hint ? hintId : undefined,
    onClick: activate,
  };

  return href && !blocked ? (
    <Menu.Item component="a" href={href} {...shared}>
      {body}
    </Menu.Item>
  ) : (
    <Menu.Item {...shared}>{body}</Menu.Item>
  );
}
