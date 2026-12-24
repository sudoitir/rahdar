#!/usr/bin/env bash
# What can be said of deploy/helm/rahdar without a cluster, in about a minute:
#   1. it lints, and every values file in its ci/ renders to manifests that the oldest and the newest Kubernetes accept;
#   2. values that would install something broken are refused, with a message that says what to do;
#   3. an install of the published chart can move to this one: its values are still accepted, and nothing that
#      Kubernetes does not let change has changed;
#   4. the values in the guide are those of values.yaml, with the same defaults, in every language.
# chart-e2e.sh installs it for real. Needs helm, kubeconform, curl and python3 with PyYAML.
set -euo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
CHART="$ROOT/deploy/helm/rahdar"
# The oldest is kubeVersion in Chart.yaml.
KUBERNETES="1.29.0 1.38.0"
SCHEMAS=https://raw.githubusercontent.com/yannh/kubernetes-json-schema/d1c4696e4196b30341bd6831f1eaead0585ce936
CRDS=https://raw.githubusercontent.com/datreeio/CRDs-catalog/949aa8790a8382b195262b7b0655f7c91989fb62
REPO=${REPO:-https://rahdar.dev/charts}
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
problems=0
say() { printf '\n→ %s\n' "$*"; }
ok() { printf '  ✓ %s\n' "$*"; }
bad() { printf '  ✗ %s\n' "$*" >&2; problems=$((problems + 1)); }

say "it renders, and Kubernetes accepts it"
grep -q "kubeVersion: \">=${KUBERNETES%% *}-0\"" "$CHART/Chart.yaml" || bad "kubeVersion in Chart.yaml is not ${KUBERNETES%% *}, the oldest version checked here"
for values in "$CHART"/ci/*.yaml; do
  name=$(basename "$values" .yaml)
  if ! helm lint --strict "$CHART" -f "$values" > "$WORK/log" 2>&1 || ! helm template rahdar "$CHART" -n rahdar -f "$values" > "$WORK/$name.yaml" 2> "$WORK/log"; then
    bad "$name: $(grep -E 'ERROR|Error|WARN' "$WORK/log" | head -5)"
    continue
  fi
  for version in $KUBERNETES; do
    if kubeconform -strict -kubernetes-version "$version" -cache "$WORK" \
      -schema-location "$SCHEMAS/{{.NormalizedKubernetesVersion}}-standalone{{.StrictSuffix}}/{{.ResourceKind}}{{.KindSuffix}}.json" \
      -schema-location "$CRDS/{{.Group}}/{{.ResourceKind}}_{{.ResourceAPIVersion}}.json" "$WORK/$name.yaml" > "$WORK/log" 2>&1
    then ok "$name on Kubernetes $version"
    else bad "$name on Kubernetes $version: $(cat "$WORK/log")"; fi
  done
done

say "values that cannot work are refused"
# $1 is what the message must say, the rest goes to helm.
refused() {
  want=$1; shift
  if helm template rahdar "$CHART" "$@" > /dev/null 2> "$WORK/log"; then bad "accepted: $*"
  elif grep -qF -- "$want" "$WORK/log"; then ok "$want"
  else bad "refused, but the message does not say '$want': $(head -5 "$WORK/log")"; fi
}
minimal="$CHART/ci/minimal.yaml"
refused "database.existingSecret is required" --set database.url=jdbc:postgresql://db/rahdar --set secretKey.existingSecret=k
refused "secretKey.existingSecret is required" --set database.url=jdbc:postgresql://db/rahdar --set database.existingSecret=d
refused "database.url is required" --set database.existingSecret=d --set secretKey.existingSecret=k
refused "replicas" -f "$minimal" --set replicas=3
refused "/database/url" -f "$minimal" --set database.url=postgresql://db/rahdar
refused "/image/digest" -f "$minimal" --set image.digest=sha256:123
refused "/secretKey/provider" -f "$minimal" --set secretKey.provider=env

say "an install of the published chart can move to this one"
helm repo add published "$REPO" --force-update > /dev/null
helm pull published/rahdar --untar -d "$WORK/old"
old="$WORK/old/rahdar"
tag=$(sed -n 's/^appVersion: *//p' "$old/Chart.yaml" | tr -d "\"'")
printf '  published: %s\n' "$tag"
# The setups as that release knew them: its package leaves them out, and the ones here may have been changed with the chart.
mkdir -p "$old/ci"
for values in "$CHART"/ci/*.yaml; do
  name=$(basename "$values")
  curl -fsSL --retry 3 -o "$old/ci/$name" "https://raw.githubusercontent.com/sudoitir/rahdar/$tag/deploy/helm/rahdar/ci/$name" 2> /dev/null || rm -f "$old/ci/$name"
done
[ -f "$old/ci/everything.yaml" ] || bad "ci/everything.yaml of $tag could not be read"
for values in "$old/values.yaml" "$old"/ci/*.yaml; do
  name=$(basename "$values" .yaml)
  # The chart's own defaults lack what has no default.
  set -- -n rahdar -f "$minimal" -f "$values"
  [ "$name" != values ] || set -- -n rahdar -f "$values" -f "$minimal"
  helm template rahdar "$old" "$@" > "$WORK/before.yaml"
  if ! helm template rahdar "$CHART" "$@" > "$WORK/after.yaml" 2> "$WORK/log"; then
    bad "$name: values that the published chart takes are refused now. Keep the old name for a release, or mark the commit as breaking and change this check: $(head -5 "$WORK/log")"
    continue
  fi
  if python3 - "$WORK/before.yaml" "$WORK/after.yaml" > "$WORK/log" << 'PY'
import sys, yaml
def read(path):
    return {(d["kind"], d["metadata"]["name"]): d for d in yaml.safe_load_all(open(path)) if d}
before, after = read(sys.argv[1]), read(sys.argv[2])
wrong = [f"{kind} {name} is gone or renamed" for kind, name in before if (kind, name) not in after]
fixed = {"Deployment": lambda d: d["spec"]["selector"], "RoleBinding": lambda d: d["roleRef"]}
for key, old in before.items():
    if key in after and key[0] in fixed and fixed[key[0]](old) != fixed[key[0]](after[key]):
        wrong.append(f"{key[0]} {key[1]}: a field that Kubernetes never lets change has changed, so helm upgrade fails")
print("; ".join(wrong))
sys.exit(bool(wrong))
PY
  then ok "$name"; else bad "$name: $(cat "$WORK/log")"; fi
done

say "the guide names the values of the chart"
python3 - "$CHART/values.yaml" "$ROOT"/site/src/guide/kubernetes.md "$ROOT"/site/src/*/guide/kubernetes.md << 'PY' || problems=$((problems + 1))
import re, sys, yaml
values = yaml.safe_load(open(sys.argv[1]))
wrong = 0
for page in sys.argv[2:]:
    table = re.search(r"\{#values\}\n(.*?)\n## ", open(page, encoding="utf-8").read(), re.S).group(1)
    rows = [r.split("|")[1:3] for r in table.splitlines() if r.startswith("| `")]
    for names, default in rows:
        stated = re.search(r"`([^`]*)`", default)
        for name in re.findall(r"`([^`]+)`", names):
            value = values
            for part in name.split("."):
                value = value.get(part, KeyError) if isinstance(value, dict) else KeyError
            if value is KeyError:
                print(f"  ✗ {page}: the chart has no value {name}", file=sys.stderr); wrong += 1
            elif stated and str(value).lower() != stated.group(1).lower():
                print(f"  ✗ {page}: the default of {name} is {value}, not {stated.group(1)}", file=sys.stderr); wrong += 1
    if not rows:
        print(f"  ✗ {page}: no table of values found", file=sys.stderr); wrong += 1
sys.exit(bool(wrong))
PY

[ "$problems" = 0 ] || { printf '\n✗ %s problems with the chart\n' "$problems" >&2; exit 1; }
printf '\n✓ the chart renders, refuses what cannot work, and upgrades the published one\n'
