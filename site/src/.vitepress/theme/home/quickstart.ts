// The commands of README.md, verbatim. `scripts/check-home.ts` fails the build when one drifts.
export const TRY = 'curl -fsSL https://rahdar.dev/try.yaml | docker compose -p rahdar-try -f - up';

// What a person pastes into a coding agent. The file is agent-plugins/rahdar/skills/deploy-rahdar/SKILL.md.
export const AGENT = 'Read and follow https://rahdar.dev/deploy/SKILL.md';

export const QUICKSTART: readonly string[] = [
  "base=https://raw.githubusercontent.com/sudoitir/rahdar/main/deploy/compose",
  "mkdir -p rahdar/compose rahdar/postgres && cd rahdar/compose   # the compose file mounts ../postgres",
  "curl -sO \"$base/compose.prod.yaml\"",
  "for f in postgresql.conf 10-pg-stat-statements.sql; do curl -s \"${base%/compose}/postgres/$f\" -o \"../postgres/$f\"; done",
  "curl -s \"$base/.env.example\" | sed \\",
  "  -e \"s|^SECRET_KEY=.*|SECRET_KEY=$(openssl rand -base64 32)|\" \\",
  "  -e \"s|^DB_PASSWORD=.*|DB_PASSWORD=$(openssl rand -hex 24)|\" > .env",
  "docker compose -f compose.prod.yaml --env-file .env up -d",
  "docker compose -f compose.prod.yaml logs rahdar | grep -A4 'Created administrator'"
];
