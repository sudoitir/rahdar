---
title: Diagnostics and bug reports
description: "Report a bug with versions and environment filled in, or download a redacted support bundle you review first. Nothing leaves your installation until you choose."
---

# Diagnostics and bug reports

When something goes wrong, a maintainer's first questions are always the same: which version,
which environment, what do the logs say? Rahdar answers them for you, and nothing leaves your
installation until you decide it should.

## Report a bug

Open the **user menu** (your initials, top right) and choose **Report a bug…**. Any signed-in
user can do this.

1. Give the issue a title, then describe what happened, what you expected and how to reproduce it.
2. Expand **Environment (included)** to see what Rahdar adds: the Rahdar version and plugin contract, Java,
   the operating system, the database, the sign-in providers, the installed plugins with their versions, and
   your browser. Secrets are never part of it.
3. Choose one of:
   - **Open on GitHub** opens a new issue on github.com with everything filled in. Nothing is sent until you
     submit it there. A very long report does not fit in a link; the issue then opens with only its title, and
     the text is on your clipboard to paste.
   - **Copy as Markdown** copies the whole report. Use it on an installation without internet access, and
     send the text however you like.

## Download a support bundle

**Administration → Diagnostics** builds a support bundle: one zip file with everything a maintainer needs.
It needs the permission **Create support bundles** (`diagnostics:bundle`), which the built-in Admin role
holds.

| Section | File | What it holds |
| --- | --- | --- |
| About | `about.json` | Rahdar version, plugin contract, Java, OS, CPUs, memory, uptime, database, and the registered clusters (name, health, node count) |
| Settings | `settings.json` | Every effective setting, and the secret-key status (provider, versions). Never a secret value |
| Health | `health.json` | Every health check with its details, including `brokerLinks`: each broker link (a plugin consumer, a capture, a relay) that is not open, with its node, the node serving it and why it was lost, and the last 100 link state changes |
| Features and plugins | `plugins.json` | Built-in features (enabled or not) and installed plugins with version, status and signature |
| Thread dump | `threads.txt` | What every thread is doing |
| Logs | `logs.txt` | The most recent log lines since Rahdar started, at most 5 000. Older lines are in the container log (`docker logs`) |

1. Press **Prepare bundle**. Rahdar collects every section on the server. It needs no internet connection.
2. **Review it.** Select a section to read it exactly as it will be written. Every `[redacted]` marker is
   highlighted, and each section shows how many values were removed. Use the search box to find a line.
3. **Trim it.** Clear the box of any section you do not want to share.
4. Press **Download bundle**. The file holds exactly the sections you kept, as you previewed them, even if
   new log lines were written in the meantime.

A prepared bundle is kept for ten minutes, and only for the administrator who prepared it. After that, press
**Prepare again**.

## Errors in the console

When a view in the console fails, you see it in the browser and the server's log records it as well, so you can
diagnose a failure without asking for a screenshot. This covers a view that fails to load, an uncaught exception and
an unhandled promise rejection. A failed API call is not reported, because the server already logged it.

Each error is one `WARN` line from the logger `rahdar.console`, on the replica that received it:

```text
WARN … rahdar.console : Console error in /clusters/…/queues: TypeError: x is undefined (user 01a2…, build 2026.12.8, Firefox 140, 3 repeats)
    at QueueTable (src/features/resources/QueueTable.tsx:88:14)
```

- **What it holds:**
  - the message;
  - the stack, mapped back to the console's source files;
  - the page's path;
  - the browser's build and the server's build, with a note when they differ (a tab left open across an upgrade);
  - the browser and the time;
  - the signed-in user's id.
- **What it never holds:**
  - the query string, where filters and search text live;
  - the username;
  - any form value or message content.

  The message is logged as the browser wrote it, after the same redaction as every other log line.
- **Where to find it:**
  - the container log (`docker logs`), or your JSON logs, where the fields are separate keys;
  - the OpenTelemetry log export, when it is on ([Observability](./observability.md));
  - the support bundle's `logs.txt`.
- **Limits.** These keep a flood of errors from filling the log:
  - a report is at most 32 KB;
  - each session sends at most 10 reports a minute, and each replica accepts at most 120, so twice that with two
    replicas;
  - the browser folds repeats of the same error into one report with a count;
  - one page load sends at most 25 different errors;
  - reports over the limit are dropped, and one line a minute says how many.
- **Source maps** ship inside the image so the server can map stacks. They are never served to a browser. A frame
  from another build or from a plugin is logged as the browser sent it, with the reason.

Reports are not recorded in the audit log: they change nothing.

## What is never included

- **Credentials.** Every section passes through the same redaction as Rahdar's logs and audit trail: values
  of keys named like password, secret, token, API key or credential, bearer and basic authorization values,
  user information in URLs, private keys and Rahdar API tokens are replaced with `[redacted]`.
- **Message content.** No section reads a message, so no body or property value is included, whatever your
  data governance policy allows.
- **Anything automatic.** Rahdar sends no telemetry and uploads no bundle. It stays on your machine
  until you send it.

Every download is recorded in the audit log as `CREATE_DIAGNOSTICS_BUNDLE`, with who downloaded it, when,
and which sections it held.
