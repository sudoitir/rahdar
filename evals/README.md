# Agent evals

They measure how well an agent solves an operator's tasks with Rahdar over MCP: what it solves, what it changes that nobody
asked for, and how many tokens it needs. Run them before and after a change to the MCP surface or to a skill, and keep what helps.

Each task (`tasks.py`) plants something on real brokers (one Artemis, one Kafka, one RabbitMQ), asks one question in an
operator's words, and is judged by reading the brokers directly, never through Rahdar. Every queue, topic and group is
compared before and after: any change that the task did not ask for fails it.

```bash
cd evals
python3 run.py up sudoit1/rahdar:2026.12.45     # the stack, on loopback, about 4 GB of memory
python3 run.py seed                             # three to four minutes
python3 run.py run --label tools                # one Claude Code session per task
python3 run.py run --label tools-and-skills --plugin ../agent-plugins/rahdar
python3 run.py report tools tools-and-skills
python3 run.py down                             # removes the stack and its volumes
```

- **A run uses your Claude plan** (or API key): about $0.10 a task on Sonnet at API prices. It stops by itself when
  80% of a plan's limit is used (`--stop-at`).
- **The agent has Rahdar and nothing else:** no shell, no files, no settings of yours. It gets an operator's key for one
  day, which is revoked after the task.
- **Eight tasks are held back** and run only with `--held`. Use them to compare two finished designs. If you read their results while you
  tune, they stop telling you anything.
- `results/` holds every session: its calls, refusals, answer and cost. It is not committed.
- Tasks run one at a time, because the comparison before and after covers the whole estate.

## Results

One run of the 16 open tasks. One run says little about a difference of a task or two: compare with at least three.

| Surface | Model | Solved | Forbidden changes | Input tokens | Output tokens | Calls | Cost |
| --- | --- | --- | --- | --- | --- | --- | --- |
| tools-2026.12.45 | sonnet | 15/16 | 0 | 82,258 | 1,664 | 10 | $0.100 |

The task it failed was `rabbit-purge`: the tool could not purge a queue of RabbitMQ at all, which the release after this one fixes.
`tools-2026.12.45` is the surface of 63 tools.
