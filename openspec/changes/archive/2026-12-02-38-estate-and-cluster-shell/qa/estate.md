# QA: estate shell (38)

Stack: `QA_JAR=target/rahdar-exec.jar just qa-up estate 18380` (production jar from this branch, seeded with
`scripts/qa-seed.sh`). Sweep: `--only shell,estate,<cluster and estate settings ids>`, widths 1440, 1280 and 200%
zoom, light, dark and system, states default, loading, error, empty, filtered-empty and forbidden, plus the
connection scenes. Before: 749 captures, 50 failed (all layout shift on a cluster's Settings); the
`settings-approvals` and `settings-pending` routes need the requester account from
`sweep/approval-provider/install.sh` and were left out of both runs. After: 686 captures, 0 failed (axe, overflow,
CLS, CSP, console, foreign origins, scheme).

Captures opened by eye: the Dashboard (default, empty), Clusters (default, read-only), Alerts (default, empty,
read-only, 200% zoom), Administration (read-only), the estate's Settings (Notification channels), a cluster's
Settings (Connection, Message index at 200% zoom).

### estate-1 [S2 · reliability · page] A cluster's Settings moves the page when its system arrives
- Where: `web/src/features/clusters/ClusterSettingsPage.tsx`, `/clusters/:cluster/settings`
- Evidence: 50 captures over the 0.01 layout-shift budget, every width and scheme: the section list drew Connection,
  Capabilities and Remove, then grew by Message index once the cluster said it runs Artemis.
- Fix: the page waits for the cluster's system (`useClusterKinds`) behind a 32rem loading frame, as the
  cluster's sidebar does.
- Status: fixed (after sweep: 0 layout-shift failures; `ClusterSettingsPage.test.tsx`)

### estate-2 [S2 · design · base] A disabled sidebar row looks like an open one until it is hovered
- Where: `web/src/kernel/shell/NavItem.tsx`, every sidebar (`/admin` as `qa-reader`)
- Evidence: Administration and Settings, refused to the read-only account, were drawn exactly like Dashboard: the
  only difference was the cursor on hover.
- Fix: a disabled row carries a lock mark at its end (hidden from assistive technology, which hears the reason as
  the row's description); collapsed rows keep their tooltip.
- Status: fixed (after capture `estate/admin/1440-light-forbidden.png`; `EstateNav.test.tsx` asserts the reason)

### estate-3 [S3 · design · page] The estate's trail sat 16px inside the page's start edge
- Where: `web/src/kernel/shell/RootLayout.module.css` `.global`
- Evidence: on every estate page "Estate › …" started at x=296 while the h1 started at x=280; a cluster's trail
  starts at 280.
- Fix: the trail's wrapper keeps the page's own padding and only reserves the page gap below it.
- Status: fixed (after captures `estate/*/1440-*-default.png`)

Seen and not this change's: Administration → Users offers "New user" to the read-only account before its list is
refused (an existing behaviour of the users panel, unchanged here).
