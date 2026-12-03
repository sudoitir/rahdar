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
