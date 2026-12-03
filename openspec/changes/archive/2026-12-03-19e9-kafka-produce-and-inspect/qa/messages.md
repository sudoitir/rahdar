# QA: the topic's message page (19e9)

Sweep: `messages-orders`, widths 1440 and 1280, light, dark and system, signed in as the administrator and the read-only account.
Before: 105 captures, 61 failed. After: 105 captures, 0 failed; axe, overflow, CSP, console, failed and foreign requests all 0; worst layout shift 0.0027.
The after run served this branch's build (`vite preview`) in front of the QA stack's API, so the CSP check read the stack's API responses, not its `index.html`.

### messages-1 [S2 · design · page] The toolbar, filter and grid moved down 58 px late (CLS 0.19)
Where: the topic's message page, every state.
Evidence: `shiftSources` at 4.6 s: the filter field moved from beside the browse controls to its own row, and the notice and grid went with it. The "Next records" button arrives with the page and its long label no longer fitted the row, so it wrapped the filter. The filter field was widened by this change (26 rem, enabled), which is what tipped the row; the 6.5 rem reserved band under the description was already on `main`.
Fix: the filter always sits on its own row (`.rowBreak`), so nothing arriving in the browse row can wrap it; the scan notice sits beside the filter in a slot the row already holds and says "Reading the log…" while the read is on its way; the filter keeps a line for a refusal, so a refusal adds no height; "Next records" is short on screen and keeps its full name for assistive technology, so adding the Offset field does not wrap the row at 1280.
Status: fixed. The same causes made from-offset and from-time shift at 1280; they pass.

### messages-2 [S3 · design · page] A 90 px empty band under the page description
Where: the topic's message page, under "Every partition. Only committed records are shown…".
Evidence: `.stableHeading` reserved 6.5 rem for a sentence that arrives with the page, on `main` as well.
Fix: a topic says how it is read from the first paint, so nothing is reserved.
Status: fixed.

### messages-3 [S2 · reliability · page] Produce and Follow were refused against the live backend (400 "is a subscription")
Where: produce preview, produce, and the follow ticket.
Evidence: the requests went to `kafka.group-topic/billing%2Forders/messages/…`; the server answers 400 "Invalid resource id: a subscription, which this does not apply to". The mocked tests named the subscription, so they passed.
Fix: the page reads the subscription's destination (the topic) and sends produce and follow to it; the dialog is disabled with its reason until the topic is known. The tests now answer for the topic.
Status: fixed. produce-preview, produce-stale-stub, follow-running and follow-paused pass.

### messages-4 [S3 · design · page] The produce dialog was titled with the subscription
Where: the produce dialog title ("Produce to billing/orders") against the hold ("orders").
Fix: the title names the topic, from its resource.
Status: fixed.

### messages-5 [S4 · design · page] The Partition description wrapped into a 150 px column
Where: the produce dialog.
Fix: only the input and its steppers are limited to 12 rem; the description runs the width of the dialog.
Status: fixed.

### messages-6 [S4 · design · page] The help text beside Follow and Export crowded the controls
Where: the toolbar's end, at 1280.
Fix: the controls sit together and the help is dimmed text under them.
Status: fixed.

### messages-7 [S3 · design · page] The page notices arrived above the grid and pushed it (offset-past-end at 1280)
Where: "The start does not place this page" and the retention notices, once the compact layout put the grid inside the first screen.
Fix: a topic's page notices sit in the slot beside the filter with the scan notice.
Status: fixed.

## Round 2

### messages-8 [S2 · design · base] After Preview, the hold was below the dialog's fold
Where: the produce dialog, 1440 light.
Fix: Preview, Cancel and the hold form a footer that stays at the foot of the dialog while the form scrolls under it; a preview that arrives below the fold is scrolled into view, clear of the footer, without moving the fields above it.
Status: fixed.

### messages-9 [S3 · design · page] The preview showed enum names ("0 bytes, NONE, validated")
Fix: words ("No key", "14 bytes of text", "from base64"); a registry side says "encoded against <subject> v<N>" and "validated against <subject> v<N>"; text, JSON and base64 say nothing about validation.
Status: fixed.

### messages-10 [S2 · reliability · page] A Kafka record's detail claimed a type and a priority
Where: the record detail of a topic.
Evidence: "Type default" and "Priority 4" under "Headers"; the server sends queue defaults for those fields on a log.
Fix: a record (no node) shows a "Record" group of partition, offset, written time, size, key and, for a tombstone, that it has no value. The queue's envelope is unchanged. The server's defaults are ignored, not shown.
Status: fixed; the backend may send null for those fields on a log.

### messages-11 [S2 · design · page] The detail drawer's notice and Body ran off its right edge at 1280
Fix: a drawer's scroll area lays its content out as a table, so one unbroken line widened it. The content now takes the drawer's width, and the body scrolls inside its own labelled, focusable block (axe: scrollable-region-focusable).
Status: fixed.

### messages-12 [S3 · design · page] "A tombstone is not an empty record" on a record that is not a tombstone
Fix: the reason is worded per case: a tombstone says it has no value to decode; any other record says its payload does not start with a schema id.
Status: fixed.

### messages-13 [S4 · design · page] The paused count was said twice
Fix: the badge says "Paused · N waiting"; the button says "Resume".
Status: fixed.

After: 105 captures, 0 failed; axe, overflow, CSP, console, failed and foreign requests all 0; worst layout shift 0.0035.
