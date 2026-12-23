---
name: rahdar-safe-interactions
description: >
  Use when building or changing a form with paired or dependent fields, a destructive or bulk action,
  or anything the approval gate can hold (an access change, a settings change set, a plugin action,
  an MCP tool) in Rahdar. Covers pair validation that clears when the cause is fixed,
  previews, press-and-hold confirmation, what follows an action, edit conflicts, and the approval gate's invariants: no per-action requester fields,
  two approvers, and break-glass as the only recovery.
---

# Rahdar safe interactions

## 1. A pair of fields (username and password, new password and confirmation)

Mantine's `validateInputOnBlur` checks only the field that was left. A message on the first field of a pair
therefore stays after the second one is filled in, until the operator edits the first again.

- Put the message on the **member that is missing**, and say what to do: "Enter the password for this
  username, or clear the username." (`pairProblems` in `ui/formPairs.ts`).
- Call `useRevalidatePairs(form, [['username','password']])` so an edit of either member re-checks the
  members that show a message, clearing it once the pair is complete.
- Leaving the first field of a pair is not an error: the second has not been reached. Validate the pair when
  the operator leaves the second, or on submit.
- Test both directions: fill one, leave, fill the other, no message anywhere; clear one again, the message is
  on the empty one.
- Grep traps: a `validate` function that reads another field (`values.` or `(v, values)`) without
  `useRevalidatePairs`; the same message placed on both fields.

## 2. Confirming something that cannot be undone

`ConfirmDialog tone="danger"` renders `HoldToConfirm`: a button that fills with red while it is held (1.5 s,
`--as-hold-duration`) and acts only when full (ADR-0186). Mouse, touch, pen, or Space/Enter.

- The button's label is the action **with its count**: "Delete 37 queues", not "Delete". The dialog's
  `consequence` states the blast radius (resource, nodes, data) first.
- **Show before and after per part** when the change has parts: an offset reset lists each partition now, after, and the
  effect in messages, "skips 1,204" or "reads 88,000 again". "Reset to 02:00" stops nobody; the second does. When something
  must be stopped first, name the clients that hold it.
- **A selection says what it takes**: "Select all 1,240 that match" or the rows on this page. The server counts again for the
  preview, and a filter that changes makes a new one.
- **An unknown size is stated as unknown**, and a preview made from a list with gaps says so. A missing number reads as 0.
- **The run is pinned to its preview.** If what it would touch has changed, it refuses, and the dialog offers "Review again"
  (`reviewAgain`).
- Focus starts on Cancel. Never typing a name, a checkbox, a second click or a countdown.
- Use `tone="danger"` only for something that removes or overwrites. Leaving a page with unsaved edits,
  closing a panel or a plain save is a normal click: do not make operators hold for it.
- Outside a dialog, use `HoldToConfirm` directly (`ui/HoldToConfirm.tsx`; exported from the SDK).
- **Which part scrolls:** by default the consequence scrolls in its box and the hold stays in view. A review made of tables
  takes `scroll="dialog"`, so they keep their height. Look at it at 640 x 400, which is 200% zoom.
- A destructive icon button is at least 24 px (`1.5rem`; Mantine's `sm` is smaller) and 0.5rem from its neighbour.
- Tests: `holdButton(button)` from `src/test/hold.ts` (the test setup shortens the hold); a click must do
  nothing; a hold must act once. Keyboard: `holdByKeyboard`.
- Grep trap: `tone="danger"` on a dialog that removes or overwrites nothing. A create that still deserves a hold
  takes `hold` instead.

**After it ran**, the outcome takes the dialog's place (`result`) and says what the broker confirmed, not that the request
was sent. Then the page follows the reading the action was meant to change until it moves: "The group is reading again."
`Follow` in `features/kafka/OffsetResetView.tsx` is the example. Succeeded is not fixed, and the operator wants to know
when they can leave.

**Two people work on one incident.** A save carries the version that was read. When the server refuses it as stale, show the
item as it is now, say that somebody changed it, and ask again; never leave the old form ready to overwrite. A background
refresh does not reset a form with edits in it.

## 3. The approval gate (ADR-0179, 0181, 0184, 0187)

- **Asks the requester for nothing.** No reason, note or field per action, in core or in a plugin. A request
  is the operation, its effect and its policy. Only the approver's rejection reason exists. If a policy wants
  context, put it in the operation's display rows or its summary.
- **Two approvers or the gate locks.** A request needs someone other than its requester. With one approver
  every hold is refused, including removing the policy. So: a provider checks `ApproverPool.quorate()` before
  it starts holding and returns `enforcing() == false` while it has no policy; Rahdar refuses (409
  `approver-quorum`) an access change that would lower the approvers below two while the provider enforces or a
  built-in policy waits behind it;
  `/gate/status` and the Administration and Approvals notices say when it is already below two.
- **No fail-open path.** A lone administrator must never approve their own request, even audited. The
  recovery is the deployment's break-glass switch (environment only, ADR-0184), and the refusal text says so.
- **A new access-changing path** (a user, role, team, group-mapping or directory sync change) announces itself
  through `AccessChanges`, so the quorum guard sees it. Do not write access tables without it.
- Grep traps: `reason` added to a request or a `Hold`; a plugin action that adds its own approval field.
