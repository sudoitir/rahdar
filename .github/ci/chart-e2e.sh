#!/usr/bin/env bash
# Installs deploy/helm/rahdar on a throwaway kind cluster and asserts what an operator relies on:
#   1. the published chart installs with the release it is for, two replicas become ready, and the pod is as locked down as
#      the chart says;
#   2. an upgrade to this chart and the image under test, which keeps the values of the install, fails no request;
#   3. a killed replica is replaced and the service answers again;
#   4. the key can be read through the API server, which needs the chart's Role.
# Needs docker, kind, kubectl and helm. IMAGE is a local image. chart-check.sh is the quick part, without a cluster.
set -euo pipefail

IMAGE=${IMAGE:-rahdar:ci}
REPO=${REPO:-https://rahdar.dev/charts}
PORT=${PORT:-18190}
CLUSTER=${CLUSTER:-rahdar-chart}
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
WORK=$(mktemp -d)
export KUBECONFIG="$WORK/kubeconfig"
NS=rahdar
URL="http://127.0.0.1:$PORT"
POLLER=

say() { printf '\n→ %s\n' "$*"; }
fail() { printf '✗ %s\n' "$*" >&2; exit 1; }
k() { kubectl -n "$NS" "$@"; }

finish() {
  code=$?
  [ -z "$POLLER" ] || kill "$POLLER" 2>/dev/null || true
  if [ "$code" != 0 ]; then
    k get pods,events 2>/dev/null | tail -40 || true
    k describe pods -l app.kubernetes.io/name=rahdar 2>/dev/null | tail -60 || true
    # The one-time password is of a cluster that is about to be deleted, but a log is public.
    k logs -l app.kubernetes.io/name=rahdar --prefix --tail=40 2>/dev/null | grep -vi password || true
  fi
  kind delete cluster --name "$CLUSTER" >/dev/null 2>&1 || true
  rm -rf "$WORK"
  exit "$code"
}
trap finish EXIT

say "the published chart"
helm repo add published "$REPO" --force-update >/dev/null
helm pull published/rahdar --untar -d "$WORK/published"
FROM_IMAGE=docker.io/sudoit1/rahdar:$(sed -n 's/^appVersion: *//p' "$WORK/published/rahdar/Chart.yaml" | tr -d "\"'")
echo "  $FROM_IMAGE"

say "a kind cluster"
cat > "$WORK/kind.yaml" <<EOF
kind: Cluster
apiVersion: kind.x-k8s.io/v1alpha4
nodes:
  - role: control-plane
    extraPortMappings:
      - { containerPort: 30080, hostPort: $PORT, listenAddress: 127.0.0.1 }
EOF
kind create cluster --name "$CLUSTER" --config "$WORK/kind.yaml" --wait 120s
for image in "$FROM_IMAGE" postgres:19; do
  docker image inspect "$image" >/dev/null 2>&1 || docker pull -q "$image"
done
# Not `kind load`: it asks for every platform of an image, and Docker has only the one it pulled.
arch=$(docker version -f '{{.Server.Arch}}')
for image in "$FROM_IMAGE" "$IMAGE" postgres:19; do
  docker save --platform "linux/$arch" "$image" |
    docker exec -i "$CLUSTER-control-plane" ctr -n k8s.io images import --platform "linux/$arch" - >/dev/null
done

say "a database and the two Secrets, as an operator would have them"
kubectl create namespace "$NS"
# Every pod must pass the strictest standard Kubernetes has, or it is not admitted.
kubectl label namespace "$NS" pod-security.kubernetes.io/enforce=restricted >/dev/null
kubectl create namespace data
password=$(openssl rand -hex 16)
kubectl -n data create secret generic db --from-literal=password="$password"
k create secret generic rahdar-db --from-literal=username=rahdar --from-literal=password="$password"
k create secret generic rahdar-keys --from-literal=kek-1="$(openssl rand -base64 32)"
kubectl -n data apply -f - <<'EOF'
apiVersion: v1
kind: Pod
metadata: { name: postgres, labels: { app: postgres } }
spec:
  containers:
    - name: postgres
      image: postgres:19
      imagePullPolicy: IfNotPresent
      env:
        - { name: POSTGRES_DB, value: rahdar }
        - { name: POSTGRES_USER, value: rahdar }
        - { name: POSTGRES_PASSWORD, valueFrom: { secretKeyRef: { name: db, key: password } } }
      readinessProbe: { exec: { command: [pg_isready, -U, rahdar, -h, 127.0.0.1] }, periodSeconds: 2 }
---
apiVersion: v1
kind: Service
metadata: { name: postgres }
spec: { selector: { app: postgres }, ports: [{ port: 5432 }] }
EOF
kubectl -n data wait --for=condition=Ready pod/postgres --timeout=180s

# $1 is the chart, the rest goes to helm.
deploy() {
  chart=$1; shift
  helm upgrade --install rahdar "$chart" -n "$NS" "$@" >/dev/null
  # The chart leaves the node port to the cluster; the test needs the one kind publishes.
  k patch service rahdar --type=json \
    -p '[{"op":"replace","path":"/spec/ports/0/nodePort","value":30080}]' >/dev/null
  k rollout status deployment/rahdar --timeout=600s
}

# Until 20 requests in a row are answered, for at most 60 s after what $1 names.
steady() {
  local start good=0
  start=$(date +%s)
  while [ "$good" -lt 20 ]; do
    if curl -sf -m 2 -o /dev/null "$URL/readyz"; then good=$((good + 1)); else good=0; fi
    [ $(($(date +%s) - start)) -lt 60 ] || fail "the service did not answer steadily within 60 s of $1"
    sleep 0.2
  done
}

say "install $FROM_IMAGE"
deploy "$WORK/published/rahdar" --set image.pullPolicy=Never \
  --set database.url=jdbc:postgresql://postgres.data.svc:5432/rahdar \
  --set database.existingSecret=rahdar-db --set secretKey.existingSecret=rahdar-keys \
  --set service.type=NodePort --set resources.requests.memory=1Gi --set resources.requests.cpu=100m
curl -sf "$URL/readyz" >/dev/null || fail "the service does not answer"
# Not `grep -q`: it stops reading at the first match, and pipefail then reports kubectl's broken pipe.
k logs -l app.kubernetes.io/name=rahdar --tail=-1 | grep 'password:' >/dev/null || fail "no replica logged the one-time password"

say "the container is locked down"
pod=$(k get pods -l app.kubernetes.io/name=rahdar -o jsonpath='{.items[0].metadata.name}')
[ "$(k exec "$pod" -- id -u)" = 65532 ] || fail "it does not run as 65532"
if k exec "$pod" -- sh -c 'touch /app/x' 2>/dev/null; then fail "the root file system is writable"; fi
if k exec "$pod" -- ls /var/run/secrets/kubernetes.io 2>/dev/null; then fail "a service account token is mounted"; fi

say "upgrade to this chart and $IMAGE while requests run"
: > "$WORK/failed"; : > "$WORK/ok"
( while :; do
    # A new connection each time, as another person's browser makes one. Nobody is signed in, so 401 is the answer;
    # it has been through the application and not only the load balancer.
    status=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$URL/api/v1/clusters" || true)
    if [ "$status" = 401 ]; then echo . >> "$WORK/ok"; else echo "$(date +%T)=$status" >> "$WORK/failed"; fi
    sleep 0.1
  done ) &
POLLER=$!
# As the guide says to: the values of the install are kept.
deploy "$ROOT/deploy/helm/rahdar" --reset-then-reuse-values --set image.repository="${IMAGE%:*}" --set image.tag="${IMAGE##*:}"
[ "$(k get deployment rahdar -o jsonpath='{.spec.template.spec.containers[0].image}')" = "$IMAGE" ] || fail "it does not run $IMAGE"
sleep 10
kill "$POLLER"; POLLER=
failed=$(wc -l < "$WORK/failed" | tr -d ' '); ok=$(wc -l < "$WORK/ok" | tr -d ' ')
[ "$ok" -gt 50 ] || fail "only $ok requests were answered: $(head -3 "$WORK/failed" | tr '\n' ' ')"
[ "$failed" = 0 ] || fail "$failed of $((ok + failed)) requests failed during the upgrade: $(tr '\n' ' ' < "$WORK/failed")"
printf '  %s requests, none failed\n' "$ok"

say "kill a replica"
pod=$(k get pods -l app.kubernetes.io/name=rahdar -o jsonpath='{.items[0].metadata.name}')
k delete pod "$pod" --grace-period=0 --force >/dev/null 2>&1
steady "the kill"
k rollout status deployment/rahdar --timeout=300s

say "read the key through the API server"
deploy "$ROOT/deploy/helm/rahdar" --reset-then-reuse-values --set secretKey.provider=kubernetes
# The replica that is stopping says it is not ready while it finishes its requests, and may be asked for a moment more.
steady "the rollout"

printf '\n✓ the chart installs, upgrades without a failed request, and survives a killed replica\n'
