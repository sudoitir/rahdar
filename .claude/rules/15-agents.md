# Rule: models, agents and effort

Work inline by default. Use a subagent (`.claude/agents/`) when a side job would flood the main context, needs
another model, or is an independent review; a small task is cheaper inline. A workflow needs the user's opt-in.
Subagents do not nest.

| Role | Agent | Model | Effort |
| --- | --- | --- | --- |
| The session: edits and judgment | — | Sonnet | medium |
| Plan or design the hardest part | `planner` | Sonnet | medium |
| Review a diff or plan | `reviewer` | Sonnet | medium |
| Implement a settled task | `implementer` | Sonnet | medium |
| Run named checks, report pass or fail | `verifier` | Sonnet | low |
| Search, read many files, summarise | `explorer` (never the built-in `Explore`) | Haiku | — |

- When a result falls short: first give the agent a check it can run on itself, then move up a model at a lower
  effort. Effort never goes above `medium`: no `high`, `xhigh` or `max`, and `maxEffortLevel` in settings is `medium`.
- Almost every agent runs on Sonnet or Haiku (about 90%): every agent file pins one of them, and a review never uses Opus. Opus is for the advisor, the first `planner` of a change or the most complex work, by an explicit `model` override at dispatch.
- Never set `CLAUDE_CODE_SUBAGENT_MODEL` or `CLAUDE_CODE_EFFORT_LEVEL`; they override every agent's frontmatter.
- Hand an agent the whole task ending with "Done means: …" (the one test class or lint the change touches), and
  accept its result only with that evidence. Tell it to read narrowly and to mark what it could not confirm.
- One verification pass per change, at the end; CI runs `just verify`. Every pull request gets one independent
  review by a `reviewer` before it merges.
- When a step does not need the user, keep going; stop only when you cannot continue without them, or before
  something destructive.

## Skills that are easy to miss

- Any feature: `/opsx:propose` → `/opsx:apply` → `/opsx:archive` with `openspec-git-discipline`.
- A significant decision: `architectural-decision-records`.
- Navigation, section lists, the shell or scroll: `rahdar-navigation-and-layout`. Paired fields, a destructive
  confirmation or the approval gate: `rahdar-safe-interactions`.
- A release: `rahdar-release`.
