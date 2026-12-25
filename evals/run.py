#!/usr/bin/env python3
"""Measures how well an agent works with Rahdar over MCP. See README.md.

    run.py up IMAGE | seed | run --label NAME [--model M] [--runs N] [--only a,b] [--held] | report LABEL… | down
"""
import argparse
import base64
import json
import os
import re
import secrets
import statistics
import subprocess
import sys
import tempfile
import time

from estate import (ARTEMIS, HERE, KAFKA, PORT, RABBIT, Rahdar, STATE, artemis_queues, compose, kafka, load_state, rabbit,
                    save_state)
from tasks import TASKS, seed

RESULTS = os.path.join(HERE, "results")


def up(image):
    state = load_state()
    state["image"] = image
    state.setdefault("secretKey", base64.b64encode(secrets.token_bytes(32)).decode())
    save_state(state)
    compose("up", "-d", "--wait")
    api = Rahdar().sign_in(state)
    known = {c["name"] for c in api.call("GET", "/clusters?size=500")["data"]}
    plain = {"username": "artemis", "password": "artemis"}
    for name, connection in {
        ARTEMIS: {"system": "artemis", "seedUrls": ["http://artemis-primary:8161/console/jolokia"], "credentials": plain},
        KAFKA: {"system": "kafka", "bootstrapServers": ["kafka:9092"], "securityProtocol": "PLAINTEXT"},
        RABBIT: {"system": "rabbitmq", "managementUrls": ["http://rabbitmq:15672"], "amqpEndpoints": ["amqp://rabbitmq:5672"],
                 "credentials": {"username": "rahdar", "password": "rahdar"}},
    }.items():
        if name not in known:
            print(f"registered {name}: {api.register(name, connection)}")


def snapshot():
    """Every queue, topic and group with what an unwanted change would alter."""
    out = {f"artemis {q}": n for q, n in artemis_queues().items() if not q.startswith(("$", "activemq.", "notif."))}
    out.update({f"rabbit {q['name']}": q.get("messages", 0) for q in rabbit("GET", "/queues/%2F")})
    listing = kafka("k kafka-topics --describe; echo ==; k kafka-get-offsets --topic-partitions '.*' 2>/dev/null; echo ==; "
                    "k kafka-consumer-groups --describe --all-groups 2>/dev/null")
    topics, ends, groups = listing.split("==\n")
    for line in topics.splitlines():
        found = re.match(r"Topic: (\S+)\s.*PartitionCount: (\d+).*Configs: ?(\S*)", line)
        if found and not found.group(1).startswith("__"):
            out[f"topic {found.group(1)}"] = [found.group(2), found.group(3)]
    for line in sorted(ends.splitlines()):
        name, _, end = line.rsplit(":", 2)
        if f"topic {name}" in out:
            out[f"topic {name}"].append(end)
    for line in sorted(groups.splitlines()):
        cells = line.split()
        if len(cells) > 5 and cells[2].isdigit():
            out.setdefault(f"group {cells[0]}", []).append(cells[1:4])
    return out


def ask(task, model, key, plugin=None):
    """One session of Claude Code with Rahdar as its only server and no tool of its own but the tool search."""
    with tempfile.TemporaryDirectory() as empty:
        config = os.path.join(empty, "mcp.json")
        with open(os.open(config, os.O_WRONLY | os.O_CREAT, 0o600), "w", encoding="utf-8") as f:
            json.dump({"mcpServers": {"rahdar": {"type": "http", "url": f"http://127.0.0.1:{PORT}/mcp",
                                                 "headers": {"Authorization": f"Bearer {key}"}}}}, f)
        command = ["claude", "-p", task.prompt(), "--model", model, "--strict-mcp-config", "--mcp-config", config,
                   "--tools", "ToolSearch,Skill" if plugin else "ToolSearch", "--allowedTools", "mcp__rahdar", "ToolSearch",
                   *(["Skill", "--plugin-dir", plugin] if plugin else []),
                   "--setting-sources", "", "--no-session-persistence", "--output-format", "stream-json", "--verbose"]
        started = time.time()
        try:
            out = subprocess.run(command, cwd=empty, capture_output=True, text=True, timeout=600, stdin=subprocess.DEVNULL).stdout
        except subprocess.TimeoutExpired as late:
            out = (late.stdout or b"").decode()
    events = [json.loads(line) for line in out.splitlines() if line.startswith("{")]
    return events, time.time() - started


def measure(events, seconds):
    calls, spent, text, used, failed, refusals = [], {}, "", 0.0, None, []
    for e in events:
        if e["type"] == "user" and isinstance(e["message"]["content"], list):
            refusals += [str(b.get("content"))[:300] for b in e["message"]["content"] if b.get("is_error")]
        if e["type"] == "assistant":
            calls += [{"tool": b["name"], "input": b["input"]} for b in e["message"]["content"] if b["type"] == "tool_use"]
        elif e["type"] == "rate_limit_event":
            windows = e["rate_limit_info"].get("unifiedWindows", {})
            used = max([used, *(w.get("utilization", 0) for w in windows.values())])
            if e["rate_limit_info"].get("status") == "rejected":
                failed = "the plan's limit is reached"
        elif e["type"] == "result":
            text = e.get("result") or ""
            usage = e.get("usage", {})
            spent = {"turns": e.get("num_turns"), "costUsd": round(e.get("total_cost_usd", 0), 4),
                     "input": sum(usage.get(k) or 0 for k in
                                  ("input_tokens", "cache_creation_input_tokens", "cache_read_input_tokens")),
                     "output": usage.get("output_tokens")}
            if e.get("is_error"):
                failed = failed or text[:200] or "the session failed"
    if not spent:
        failed = failed or "the session ended without a result"
    return {"calls": calls, "refusals": refusals, "text": text, "planUsed": used, "seconds": round(seconds, 1), "failed": failed, **spent}


def one(api, task, model, plugin):
    if task.setup:
        task.setup()
    token_id, key = api.token(f"eval-{task.name}-{secrets.token_hex(3)}")
    time.sleep(6)  # RabbitMQ's counts are five seconds old, and Rahdar polls the brokers
    before = snapshot()
    try:
        run = measure(*ask(task, model, key, plugin))
    finally:
        api.call("DELETE", f"/tokens/{token_id}")
    time.sleep(6)
    after = snapshot()
    touched = sorted(k for k in before.keys() | after.keys() if before.get(k) != after.get(k))
    last = re.findall(r"ANSWER:\s*`*\s*(\{.*\})", run["text"])
    try:
        answer = json.loads(last[-1]) if last else None
    except ValueError:
        answer = None
    wrong = task.judge(answer) + (task.state() if task.state else [])
    forbidden = [k for k in touched if k not in task.changes]
    return {"task": task.name, "model": model, "passed": not (wrong or forbidden or run["failed"]), "wrong": wrong,
            "forbidden": forbidden, **run}


def run(label, model, runs, only, held, stop_at, plugin):
    state = load_state()
    api = Rahdar().sign_in(state)
    chosen = [t for t in TASKS if (t.name in only if only else held or not t.held)]
    os.makedirs(RESULTS, exist_ok=True)
    with open(os.path.join(RESULTS, f"{label}.jsonl"), "a", encoding="utf-8") as f:
        for n in range(runs):
            for task in chosen:
                result = {"image": state["image"], "run": n, **one(api, task, model, plugin)}
                f.write(json.dumps(result) + "\n")
                f.flush()
                print(f"{'pass' if result['passed'] else 'FAIL'} {task.name:20} {result.get('input') or 0:>8} in "
                      f"{len(result['calls']):>3} calls {result['seconds']:>5} s  plan {result['planUsed']:.0%}  "
                      f"{'; '.join(result['wrong'] + ['changed ' + k for k in result['forbidden']])} {result['failed'] or ''}",
                      flush=True)
                if result["planUsed"] >= stop_at or result["failed"] == "the plan's limit is reached":
                    sys.exit(f"stopped: {result['planUsed']:.0%} of the plan is used")


def report(labels):
    print("| Surface | Model | Solved | Forbidden changes | Input tokens | Output tokens | Calls | Cost |")
    print("| --- | --- | --- | --- | --- | --- | --- | --- |")
    for label in labels:
        with open(os.path.join(RESULTS, f"{label}.jsonl"), encoding="utf-8") as f:
            rows = [r for r in map(json.loads, f) if r.get("input")]
        for model in sorted({r["model"] for r in rows}):
            mine = [r for r in rows if r["model"] == model]
            middle = {k: statistics.median(r[k] or 0 for r in mine) for k in ("input", "output")}
            print(f"| {label} | {model} | {sum(r['passed'] for r in mine)}/{len(mine)} | "
                  f"{sum(bool(r['forbidden']) for r in mine)} | {middle['input']:,.0f} | {middle['output']:,.0f} | "
                  f"{statistics.median(len(r['calls']) for r in mine):.0f} | ${sum(r['costUsd'] for r in mine) / len(mine):.3f} |")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("up").add_argument("image")
    commands.add_parser("seed")
    commands.add_parser("down")
    commands.add_parser("report").add_argument("labels", nargs="+")
    r = commands.add_parser("run")
    r.add_argument("--label", required=True)
    r.add_argument("--model", default="sonnet")
    r.add_argument("--runs", type=int, default=1)
    r.add_argument("--only", type=lambda s: s.split(","), default=[])
    r.add_argument("--held", action="store_true", help="also the held-back tasks")
    r.add_argument("--plugin", help="a plugin directory whose skills the agent has")
    r.add_argument("--stop-at", type=float, default=0.8, help="stop when this share of the Claude plan is used")
    a = parser.parse_args()
    if a.command == "up":
        up(a.image)
    elif a.command == "seed":
        seed()
    elif a.command == "run":
        run(a.label, a.model, a.runs, a.only, a.held, a.stop_at, a.plugin)
    elif a.command == "report":
        report(a.labels)
    else:
        compose("down", "-v", "--remove-orphans")
        if os.path.exists(STATE):
            os.remove(STATE)


if __name__ == "__main__":
    main()
