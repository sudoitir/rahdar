"""The estate of the evals: Rahdar's API, and each broker reached directly.

A task is set up and checked on the broker itself, never through Rahdar, so a wrong answer from Rahdar cannot
pass as a right one. Standard library only.
"""
import http.cookiejar
import json
import os
import re
import secrets
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
STATE = os.path.join(HERE, ".state.json")
PORT = int(os.environ.get("EVALS_PORT", "18260"))
JOLOKIA_PORT = int(os.environ.get("EVALS_JOLOKIA_PORT", "18261"))
STOMP_PORT = int(os.environ.get("EVALS_STOMP_PORT", "18262"))
RABBIT_PORT = int(os.environ.get("EVALS_RABBIT_PORT", "18263"))

ARTEMIS, KAFKA, RABBIT = "eu-west-artemis", "us-east-kafka", "ap-south-rabbitmq"
ANYCAST = '"anycast"'


def load_state():
    if not os.path.exists(STATE):
        return {}
    with open(STATE, encoding="utf-8") as f:
        return json.load(f)


def save_state(state):
    fd = os.open(STATE, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(state, f)


def compose(*args, stdin=None, check=True):
    env = dict(os.environ)
    state = load_state()
    env.setdefault("RAHDAR_IMAGE", state.get("image", "unset"))
    env["EVALS_SECRET_KEY"] = state.get("secretKey", "unset")
    done = subprocess.run(
        ["docker", "compose", "-f", os.path.join(HERE, "compose.yaml"), *args],
        input=stdin, capture_output=True, text=True, env=env)
    if check and done.returncode:
        raise RuntimeError(f"docker compose {' '.join(args)[:200]}: {done.stderr[-800:]}{done.stdout[-400:]}")
    return done.stdout


# ── Rahdar ────────────────────────────────────────────────────────────────────

class Rahdar:
    def __init__(self):
        self.jar = http.cookiejar.CookieJar()
        self.http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
        self.last_step = -1

    def call(self, method, path, body=None):
        csrf = next((c.value for c in self.jar if c.name == "XSRF-TOKEN"), "")
        request = urllib.request.Request(
            f"http://127.0.0.1:{PORT}/api/v1{path}", method=method,
            data=None if body is None else json.dumps(body).encode(),
            headers={"Content-Type": "application/json", "X-XSRF-TOKEN": csrf})
        try:
            with self.http.open(request, timeout=60) as answer:
                text = answer.read().decode()
        except urllib.error.HTTPError as refused:
            raise RuntimeError(f"{method} {path}: {refused.code} {refused.read().decode()[:400]}") from None
        return json.loads(text) if text else None

    def code(self, secret):
        out = subprocess.run(
            [sys.executable, os.path.join(HERE, "../scripts/lib/totp.py"), secret, str(self.last_step)],
            capture_output=True, text=True, check=True).stdout.split()
        self.last_step = int(out[0])  # Rahdar takes a step once, also from another run of this script
        save_state({**load_state(), "lastStep": self.last_step})
        return out[1]

    def sign_in(self, state):
        """Signs in as the administrator; on a fresh stack also sets the password and the second factor."""
        try:
            self.call("GET", "/auth/me")
        except RuntimeError:
            pass  # the refusal still sets the CSRF cookie
        first = "password" not in state
        self.last_step = state.get("lastStep", -1)
        if first:
            log = compose("logs", "--no-log-prefix", "rahdar")
            state["password"] = re.search(r"^ *password: +(\S+)", log, re.M).group(1)
        answer = self.call("POST", "/auth/login", {"username": "admin", "password": state["password"]})
        if answer.get("status") == "SECOND_FACTOR_REQUIRED":
            self.call("POST", "/auth/second-factor", {"totpCode": self.code(state["totp"])})
        if first:
            chosen = secrets.token_hex(16)
            self.call("POST", "/auth/password", {"currentPassword": state["password"], "newPassword": chosen})
            state["password"] = chosen
            save_state(state)
            state["totp"] = self.call("POST", "/auth/mfa/totp")["secret"]
            save_state(state)
            self.call("POST", "/auth/mfa/totp/confirm", {"code": self.code(state["totp"])})
        return self

    def register(self, name, connection):
        for attempt in range(8):
            try:
                return self.call("POST", "/clusters", {
                    "system": connection["system"], "name": name, "connection": connection})["id"]
            except RuntimeError as refused:
                if attempt == 7:
                    raise
                print(f"  {name} was refused, trying again: {refused}", file=sys.stderr)
                time.sleep(10)

    def token(self, name):
        """An operator's key: everything on the clusters, nothing of Rahdar's own administration."""
        catalogue = self.call("GET", "/permissions?size=500")["data"]
        ids = [p.get("action") or p.get("id") or p.get("name") for p in catalogue]
        operator = [p for p in ids if p.split(":")[0] in OPERATOR]
        minted = self.call("POST", "/tokens", {
            "name": name, "lifetimeDays": 1,
            "grants": [{"action": p, "scopeType": "GLOBAL"} for p in operator]})
        return minted["token"]["id"], minted["value"]


OPERATOR = {"cluster", "data", "message", "destination", "subscription", "connection", "config", "route",
            "dead-letter", "access-rule", "alert", "governance", "rr", "policy", "quota", "schema", "namespace", "connector",
            "transaction"}


# ── Artemis: Jolokia to manage, STOMP to send ─────────────────────────────────

def jolokia(body):
    import base64
    request = urllib.request.Request(
        f"http://127.0.0.1:{JOLOKIA_PORT}/console/jolokia/", data=json.dumps(body).encode(),
        headers={"Authorization": "Basic " + base64.b64encode(b"artemis:artemis").decode(),
                 "Origin": "http://localhost", "Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as answer:
        out = json.load(answer)
    for one in out if isinstance(out, list) else [out]:
        if one.get("status") != 200 and one.get("error_type") != "javax.management.InstanceNotFoundException":
            raise RuntimeError(f"Jolokia: {one.get('error')}")
    return out


BROKER = 'org.apache.activemq.artemis:broker="primary"'


def queue_bean(name):
    return f'{BROKER},component=addresses,address="{name}",subcomponent=queues,routing-type="anycast",queue="{name}"'


def artemis_queues():
    """Every queue with its message count, as the broker has it now."""
    names = jolokia({"type": "read", "mbean": BROKER, "attribute": "QueueNames"})["value"]
    counts = jolokia([{"type": "read", "mbean": queue_bean(n), "attribute": "MessageCount"} for n in names])
    return {n: c.get("value") for n, c in zip(names, counts) if c.get("status") == 200}


def artemis_queue(name):
    jolokia({"type": "exec", "mbean": BROKER, "operation": "createQueue(java.lang.String)", "arguments": [json.dumps(
        {"name": name, "address": name, "routing-type": "ANYCAST", "durable": True, "auto-create-address": True})]})


def artemis_drop(prefix):
    for name in artemis_queues():
        if name.startswith(prefix):
            jolokia({"type": "exec", "mbean": BROKER, "arguments": [name, True, True],
                     "operation": "destroyQueue(java.lang.String,boolean,boolean)"})


def artemis_messages(name):
    """The messages of a queue: their properties and body."""
    found = jolokia({"type": "exec", "mbean": queue_bean(name), "operation": "browse(int,int)", "arguments": [1, 1000]})
    out = []
    for m in found["value"] or []:
        properties = {}
        for kind, value in m.items():
            if kind.endswith("Properties") and isinstance(value, dict):
                properties.update(value)
        out.append({"properties": properties, "body": m.get("text", "")})
    return out


def artemis_paused(name):
    return jolokia({"type": "read", "mbean": queue_bean(name), "attribute": "Paused"})["value"]


def artemis_send(queue, messages):
    """Sends (properties, body) pairs to a queue, which exists first."""
    artemis_queue(queue) if queue not in artemis_queues() else None
    with socket.create_connection(("127.0.0.1", STOMP_PORT), timeout=30) as s:
        s.sendall(b"CONNECT\naccept-version:1.2\nhost:localhost\nlogin:artemis\npasscode:artemis\n\n\0")
        if not s.recv(4096).startswith(b"CONNECTED"):
            raise RuntimeError("STOMP: not connected")
        for properties, body in messages:
            head = {"destination": queue, "destination-type": "ANYCAST", "persistent": "true",
                    "content-type": "text/plain", **properties}
            s.sendall(("SEND\n" + "".join(f"{k}:{v}\n" for k, v in head.items()) + "\n" + body + "\0").encode())
        s.sendall(b"DISCONNECT\nreceipt:bye\n\n\0")
        answer = b""
        while b"RECEIPT" not in answer:
            more = s.recv(4096)
            if not more or b"ERROR" in more:
                raise RuntimeError(f"STOMP: {(answer + more)[:300]!r}")
            answer += more


def artemis_dead_letter(queue, messages):
    """Sends messages to a queue and has the broker move them to DLQ, so they carry where they came from."""
    artemis_send(queue, messages)
    for _ in range(10):  # the broker skips a message it is still storing
        left = jolokia({"type": "exec", "mbean": queue_bean(queue), "operation": "browse(int,int)", "arguments": [1, 1000]})
        if not left["value"]:
            return
        jolokia([{"type": "exec", "mbean": queue_bean(queue), "operation": "sendMessageToDeadLetterAddress(long)",
                  "arguments": [int(m["messageID"])]} for m in left["value"]])
    raise RuntimeError(f"{queue} still holds messages")


# ── Kafka: its own tools, several commands to one exec ────────────────────────

def kafka(script, stdin_files=None):
    """Runs shell lines in the broker; `k <tool> …` is a Kafka tool against it."""
    prelude = 'export KAFKA_HEAP_OPTS=-Xmx128m KAFKA_JMX_OPTS=" "\nk() { t=$1; shift; "/opt/kafka/bin/$t.sh" ' \
              '--bootstrap-server localhost:9092 "$@"; }\n'
    return compose("exec", "-T", "kafka", "bash", stdin=prelude + script)


def kafka_topic(name, partitions=1, **config):
    extra = " ".join(f"--config {k.replace('_', '.')}={v}" for k, v in config.items())
    return f"k kafka-topics --create --if-not-exists --topic {name} --partitions {partitions} --replication-factor 1 {extra}\n"


def kafka_records(topic, count, partition_key=False):
    keyed = "--reader-property parse.key=true --reader-property key.separator=:" if partition_key else ""
    row = f"seq 1 {count} | sed 's/.*/k&:{{\"n\":&}}/'" if partition_key else f"seq 1 {count} | sed 's/.*/{{\"n\":&}}/'"
    return f"{row} | k kafka-console-producer --topic {topic} {keyed}\n"


def kafka_commit(group, topic, to="latest"):
    """Gives a group a position on a topic without a consumer that ever ran."""
    return f"k kafka-consumer-groups --group {group} --topic {topic} --reset-offsets --to-{to} --execute >/dev/null\n"


def kafka_lag(group):
    """(topic, partition) → (position, end) as the broker has them."""
    out = {}
    for line in kafka(f"k kafka-consumer-groups --describe --group {group} 2>/dev/null").splitlines():
        cells = line.split()
        if len(cells) > 5 and cells[0] == group and cells[3].isdigit():
            out[(cells[1], int(cells[2]))] = (int(cells[3]), int(cells[4]))
    return out


def kafka_topics():
    """Each topic → (partitions, the settings it overrides)."""
    out = {}
    for line in kafka("k kafka-topics --describe").splitlines():
        head = re.match(r"Topic: (\S+)\s.*PartitionCount: (\d+).*Configs: ?(\S*)", line)
        if head:
            pairs = re.split(r",(?=[a-z.]+=)", head.group(3)) if head.group(3) else []
            out[head.group(1)] = (int(head.group(2)), dict(p.split("=", 1) for p in pairs))
    return out


# ── RabbitMQ: its management API ──────────────────────────────────────────────

def rabbit(method, path, body=None):
    import base64
    request = urllib.request.Request(
        f"http://127.0.0.1:{RABBIT_PORT}/api{path}", method=method,
        data=None if body is None else json.dumps(body).encode(),
        headers={"Authorization": "Basic " + base64.b64encode(b"rahdar:rahdar").decode(),
                 "Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as answer:
        text = answer.read().decode()
    return json.loads(text) if text else None


def rabbit_queue(name, messages=0):
    rabbit("PUT", f"/queues/%2F/{name}", {"durable": True})
    for n in range(messages):
        rabbit("POST", "/exchanges/%2F/amq.default/publish", {
            "routing_key": name, "payload": json.dumps({"n": n}), "payload_encoding": "string",
            "properties": {"delivery_mode": 2}})


def rabbit_exchange(name, kind, bindings):
    rabbit("PUT", f"/exchanges/%2F/{name}", {"type": kind, "durable": True})
    for queue, key in bindings:
        rabbit("POST", f"/bindings/%2F/e/{name}/q/{queue}", {"routing_key": key})


def rabbit_depth(name):
    """Ready messages, once two reads a second apart agree: the management API's counts are a few seconds old."""
    last = None
    for _ in range(12):
        now = rabbit("GET", f"/queues/%2F/{name}").get("messages")
        if now is not None and now == last:
            return now
        last = now
        time.sleep(3)
    return last
