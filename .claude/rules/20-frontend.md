# Rule: how the frontend behaves

The operator is tired, on call, and may be about to do something irreversible. This file holds only what is easy to get
wrong. The parts and tokens are in `docs/design-system.md` and at `/design-system` in the app. Load `rahdar-data-screens` for
a table, list, figure or time, `rahdar-charts-and-investigation` for a chart, lag or an alert, `rahdar-broker-system` for a
system's seams.

## Mutations

- **Four outcomes:** pending, succeeded, failed, partly succeeded. A fan-out over nodes is most often partial; show it
  with `ui/NodeOutcomeSummary.tsx`, in the preview and in the result.
- **A destructive action states its reach first**: the resource, the nodes, how much data. It is confirmed by holding a
  button that names the action and count (`ConfirmDialog tone="danger"`).
- **An unavailable estimate is stated, never omitted.** A missing number reads as zero.
- **A failure states its cause and the next action.** Outcomes are announced through `aria-live`.

## Feature and permission gating

- **Name the feature, never test a system id or version** (`kernel/clusterFeatureIds.ts`, `useClusterFeature.ts`,
  `featureGate`). What the cluster cannot do is not shown; Supported features lists it with the reason, and an address,
  palette entry or shortcut that leads to it explains itself. Words that belong to one system stay in its own feature.
- **A missing permission stays visible and disabled with its reason**, reachable by keyboard (`kernel/auth/useCan.ts`).
- **What the broker refuses the connection's account stays visible and disabled too** (`REFUSED`), for that feature only, with
  the grant in Supported features. The server still lets the request through: the broker has the last word.
- **Unknown is not unavailable.** While a feature or a grant is still loading, the control is shown and enabled.

## Forms

- Validate on blur with the message beside the field. Never disable submit silently; focus the first invalid field.
- A field that can never change is shown as a fact, not as a disabled input.
- Paired fields re-check on every edit of either (`ui/formPairs.ts`). The approval gate asks the requester for nothing.
  See the `rahdar-safe-interactions` skill.

## Empty and error states

Empty, filtered-empty and unreachable are three different things. Empty says the next action in one line; filtered-empty
offers to clear; a partial view says "Some nodes didn't answer. Results may be missing." When a refresh fails, the last
values stay on screen, marked with the time they were read.

## Words

- Lead with the fact or the action. A page description has at most 12 words, an empty state 20, a danger dialog 40.
- Say what happens, not how Rahdar does it: no ADR numbers, method names or design reasons on screen.
- Do not define a term the operator's broker already uses, and do not say what a page does not do.
- One name per concept. A caveat appears once, where the decision is made.
- Always state loss, uncertainty and missing access, with the next step.
- `web/src/words.guard.test.ts` fails a text over 40 words, an em dash, a decision's number and a retired name.

## Navigation and layout

Load `rahdar-navigation-and-layout` first. One row and one heading component, geometry from `--as-nav-*`, and a change of
the page's own search never moves the scroll. The header carries the place, the sidebar carries the views.

## Presentation

- State goes in words; colour is extra emphasis for what is wrong. Contrast is measured in both schemes: Mantine's yellow
  and orange never reach 4.5:1 on white.
- `--as-*` tokens only, logical CSS properties, tabular figures in numeric columns, reduced motion honoured.
- Look at every screen you change, in light and dark, in every state you can reach.

## Code

- A feature owns `src/features/<id>/` (`feature.ts`, `api.ts`). The kernel never imports a feature; another feature is
  reached through its `index.ts` or a kernel slot.
- DTOs come from the generated `kernel/api/schema.d.ts`. Server state is TanStack Query; anything a link should restore is
  in the URL.
- `web/src/sdk` is what plugins build on: changing an export is breaking and raises the contract.
- Search values passed to another feature are cast, so the compiler does not check them: use the names its `feature.ts`
  reads.
- Tests query by role and accessible name. A destructive flow has a keyboard-only test.
