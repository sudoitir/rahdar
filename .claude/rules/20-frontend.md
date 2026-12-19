# Rule: how the frontend behaves

The binding source is the `operator-ui` capability in `openspec/specs/`. This file
is the working summary — if the two ever disagree, the spec wins and this file is
the thing that is wrong.

Rahdar's UI is an operations console. The operator is usually tired, often on
call, and about to do something they cannot undo. Every rule below exists because
the alternative misleads someone in that state.

## Mutations

- **Render four outcomes, not one.** Pending, succeeded, failed, and
  partially-succeeded. A screen that implements only the happy path is not
  finished. Where an operation fans out across nodes, partial is the outcome that
  matters most and the one most likely to be skipped.
- **A destructive action states its blast radius before it can be armed** — the
  resource, the nodes, and how much data will be destroyed. Confirm by pressing and
  holding a button that names the action and its count (`ui/HoldToConfirm.tsx`; a
  `tone="danger"` `ConfirmDialog` renders it). Never typing a name, a checkbox, a second
  click, or a countdown (ADR-0186).
- **An unavailable estimate is stated, never omitted.** An absent number reads as
  zero, which is the most dangerous possible misreading.
- **The initiating control is busy while in flight** and cannot be re-submitted.
- **Announce the outcome through an `aria-live` region.** An operator using a
  screen reader otherwise gets no signal that a destructive action completed.
- **A failure states its cause and the next action.** "Something went wrong" is not
  shippable copy.

## Feature and permission gating

The cluster's features come from one stored ledger (ADR-0258), read with `kernel/shell/useClusterFeature.ts`. Never
test a system id, a resource class, a version or a probe result in a screen: name the feature (`kernel/clusterFeatureIds.ts`).

- **Hide what the cluster cannot do.** A menu entry, row action, control, form option or section for a feature the
  connected cluster cannot do is not shown. A nav or slot entry names it with `feature`; a control uses
  `featureGate`, which returns `null` when the cluster cannot. The cluster's Supported features lists it with the
  reason and how to turn it on.
- **Every way into a hidden feature explains itself.** Its address shows `FeatureUnavailable`; the palette ranks it among
  the real results, marked "Not on this cluster" with its reason; its `g` shortcut says why. None is a 404 or a silent nothing.
- **A missing permission is not hidden.** The control stays visible and disabled, with the reason. Gate on
  `kernel/auth/useCan.ts`, never a hand-rolled grant check; the server is the enforcement point.
- **Unknown is not unavailable.** A feature that has not been established yet leaves the control shown and
  enabled, with the uncertainty stated (ADR-0049 D5).
- **The explanation is keyboard-reachable**, never hover-only. A disabled control takes no focus, so the explanation
  hangs off something that does.
- **While grants are still loading, offer the control.** "You do not have permission" before the answer arrives is a
  claim that has not been checked.

## Forms

- Every input has a **visible label**. A placeholder is not a label.
- **Validate on blur**, with the message beside its field — not only on submit.
- **Never disable submit silently.** Either show the reason, or keep it enabled and
  validate on activation.
- **Immutable is not disabled.** A field that can never change is presented as a
  fact about the resource; one that is merely unavailable right now is a disabled
  input. An operator who confuses them goes looking for the way to enable it.
- Configuration most operators will not touch goes **behind a disclosure**; the
  fields that identify the resource come first.
- **Autofocus the first invalid field** on a rejected submit.

## Empty and error states

- An empty view **teaches**: what the resource is, why there is none, and the
  action that creates one where the operator may take it.
- **Filtered-empty is not empty.** Say so, and offer to clear the filter.
- **Unreachable is not empty.** A view missing rows because a node did not answer
  says that, rather than presenting an absence as a fact.

## Navigation and layout

Load the `rahdar-navigation-and-layout` skill before touching any of this.

- **One navigation row and one group heading:** `kernel/shell/NavItem.tsx` and `NavGroup.tsx`. A
  list of a page's sections is `kernel/shell/SectionNav.tsx` (links to `?tab=<id>`, `aria-current`), never
  Mantine `Tabs` with a vertical orientation. Horizontal `Tabs` stay for a small set of views of one thing.
- **Row geometry comes from the `--as-nav-*` tokens**: left-aligned, full-width, one start edge for rows
  and group headings. A new row or heading CSS is a defect.
- **A change of the page's own search never moves the scroll.** The router resets it unless told not to;
  `app/router.ts` keeps it for `to: '.'`. Never `scrollTo(0, 0)` or an unscoped `focus()` after one.
- **The header carries the place; the sidebar carries the views** (ADR-0235, ADR-0270). The context switcher
  ("All clusters", or the cluster's name, environment, nodes and health) is in the header, through the
  `shell.context` slot, and is the one way to pick a cluster. A cluster's pages show its views in the sidebar;
  every other page shows the estate's entries (`estateNav`, `kernel/nav/estateGroups.ts`). An entry belongs to
  the estate or to the open cluster, never both. Nothing sits above the views. The breadcrumb starts at Estate on
  every page.
- **Freshness is a mark and a banner** (ADR-0052, ADR-0270). The header shows a dot and one word, with no
  ticking text; a banner under the header says Offline, Reconnecting or Paused in words, with the action that
  fits, and never appears on a first paint that loads normally.

## Interaction safety

Load the `rahdar-safe-interactions` skill before a form with paired fields, a confirmation, or anything
the approval gate holds.

- **A pair of fields that go together** (a username and its password, a new password and its
  confirmation) reports on the member that is missing and is re-checked on every edit of either
  (`ui/formPairs.ts`). A message that stays after the cause is fixed is a bug.
- **The approval gate asks the requester for nothing.** No reason, note or field per action; plugins add
  none. The approver's reason for a rejection is the only one.

## Presentation

- **Colour is never the only carrier of meaning.** State goes in words; colour is
  redundant emphasis, used only where something is wrong. A healthy view is
  near-monochrome.
- **Verify contrast, in both schemes.** The AA floor is 4.5:1 for body text.
  Measure it — do not infer the light scheme from the dark one. Mantine's yellow
  and orange ramps do not reach 4.5:1 on white at *any* step, so a light-scheme
  warning colour needs a dark amber literal.
- **Tabular figures on numeric columns**, so a difference between rows is visible
  without reading digits.
- **Semantic tokens only.** `--as-*` from `theme.css`; never a raw colour literal
  in a component. A new token only when no existing one fits.
- **Logical properties** (`inline-start`, `block-end`), never `left`/`right`.
- **Honour reduced motion.**

## Reuse

- Every table is `ui/table/DataTable`: columns come from a `columns.ts` factory with a `kind` and a
  `priority`, never pixel widths. The grid renderer is the default, with its paging, sorting, sort
  announcement and node attribution; `variant="static"` is for a small read-only set.
- A page is built from the page parts in `ui/`: `Page`, `PageHeader` (the page's only h1),
  `Section`, `Toolbar`, `EmptyState`, `ErrorState`, `LoadingState`, `StatusBadge`, `Stat` and
  `DescriptionList`. No `Title order`, no red `Alert` for a failure, no local empty state, and no
  key and value `Table`.
- Confirmations use `ui/ConfirmDialog.tsx`; a destructive one is `tone="danger"`, which renders
  `ui/HoldToConfirm.tsx`. Toasts go through `ui/notify.ts`, never `notifications.show`.
- A per-node result uses `ui/NodeOutcomeSummary.tsx`, for the preview *and* the
  result, so what was confirmed and what happened are comparable.
- DTOs come from `kernel/api/schema.d.ts`, generated. Never hand-written; a feature
  names the ones it uses in its `api.ts`.
- The SDK (`web/src/sdk/index.ts`) exports these parts for plugins. Its exports are frozen per
  release: a change to one is a breaking commit with a migration note, and raises the contract.

## Where code goes

The binding decisions are ADR-0070 and ADR-0074; `docs/architecture.md` has the map.

- **A screen belongs to a feature**: `src/features/<id>/`, named after its backend
  module. Its `feature.ts` calls `defineFeature` with its routes, navigation, palette
  groups, stream topic handlers and slot contributions, and `src/app/features.ts` lists
  it. Its hooks and query keys are in its own `api.ts`.
- **The kernel never imports a feature.** A shared screen shows another feature's
  panel through a kernel-owned slot (`kernel/slots.ts`); a new slot is a kernel change
  with a consumer, not a speculative one.
- **Another feature is reached only through its `index.ts`**, and only along an edge
  listed in `web/eslint.config.js`. Prefer a slot to a new edge.
- **Navigation** names one of the kernel's groups (`kernel/nav/groups.ts`). Adding a
  group is a kernel change.
- **Shared presentational components** are in `src/ui/`, which imports nothing of the
  app but generated DTO types.
- A feature's view is wrapped in `featureView`, so a disabled feature's address
  explains itself instead of failing.

## State ownership

Server state via TanStack Query; whatever describes what is being viewed —
filters, sort, paging, the open resource — lives in the URL so a view can be
shared and restored; transient interaction state stays local. No global store for
what a URL can hold.

## Tests

Query **by role and accessible name**, never by class or test id — the harness in
`src/test/render.tsx` is set up for it. `renderAppAt(path)` renders the composed app
over an in-memory history when the real router is what is under test. A destructive flow gets an asserted
keyboard-only pass: focus enters the dialog, escape dismisses it, focus returns to
the trigger.

## Scope

This contract applies to every screen. A screen that departs from it is a defect, not a
retrofit to schedule.