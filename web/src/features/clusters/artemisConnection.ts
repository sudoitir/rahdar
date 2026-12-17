import { pairProblems } from '../../ui/formPairs.ts';
import type { ArtemisConnection } from './api.ts';
import { defaultPattern } from './connectionWords.ts';
import { normaliseSeeds, type NormalisedSeed, type SeedRow } from './normaliseSeeds.ts';
import { isValidPattern } from './pattern.ts';

export interface ArtemisFields {
  seed: string;
  moreSeeds: SeedRow[];
  username: string;
  password: string;
  coreUsername: string;
  corePassword: string;
  tlsBundle: string;
  /** What the operator typed in the pattern field; empty while the field follows the first seed. */
  pattern: string;
}

export const ARTEMIS_EMPTY: ArtemisFields = {
  seed: '',
  moreSeeds: [],
  username: '',
  password: '',
  coreUsername: '',
  corePassword: '',
  tlsBundle: '',
  pattern: '',
};

export const ARTEMIS_PAIRS: [string, string][] = [
  ['username', 'password'],
  ['coreUsername', 'corePassword'],
];

export { seedRow as newSeedRow } from './normaliseSeeds.ts';

/** What is wrong with the management URLs typed in one box, or null: the first token that cannot be used. */
function seedProblem(value: string): string | null {
  for (const seed of normaliseSeeds(value)) {
    if (seed.url === null) return `Couldn't make sense of: ${seed.original}`;
    if (new URL(seed.url).username) return 'Put the account in the Management account fields, not in the URL.';
  }
  return null;
}

/** Every management URL typed, normalised, and what is wrong with the boxes that hold them. */
export function seedsOf(f: ArtemisFields): { urls: string[]; problems: Record<string, string> } {
  const urls: string[] = [];
  const problems: Record<string, string> = {};
  [f.seed, ...f.moreSeeds.map((row) => row.url)].forEach((value, i) => {
    const path = i === 0 ? 'seed' : `moreSeeds.${i - 1}.url`;
    const issue = seedProblem(value);
    if (issue) problems[path] = issue;
    for (const seed of normaliseSeeds(value)) {
      if (seed.url && !urls.includes(seed.url)) urls.push(seed.url);
    }
  });
  if (urls.length === 0 && !problems.seed) problems.seed = 'Add at least one management URL.';
  return { urls, problems };
}

/** The addresses the form rewrote, for "Normalised to:". */
export function rewrittenSeeds(f: ArtemisFields): NormalisedSeed[] {
  return [f.seed, ...f.moreSeeds.map((row) => row.url)]
    .flatMap((value) => normaliseSeeds(value))
    .filter((s) => s.url && s.url !== s.original);
}

/** The management URL pattern in force: what was typed, or the one the first seed implies. */
export const patternOf = (f: ArtemisFields): string => f.pattern || defaultPattern(seedsOf(f).urls[0]);

/** What is wrong with the values as they stand, by field: the form can be sent only when this is empty. */
export function artemisProblems(values: ArtemisFields): Record<string, string> {
  const problems = seedsOf(values).problems;
  if (values.pattern && !isValidPattern(values.pattern)) {
    problems.pattern = 'Use http(s)://{host}[:port][/path], with {host} as the whole host.';
  }
  return {
    ...problems,
    ...pairProblems(
      {
        name: 'username',
        value: values.username,
        missing: 'Enter the username for this password, or clear the password.',
      },
      {
        name: 'password',
        value: values.password,
        missing: 'Enter the password for this username, or clear the username.',
      },
    ),
    ...pairProblems(
      {
        name: 'coreUsername',
        value: values.coreUsername,
        missing: 'Enter the Core username for this password, or clear the password.',
      },
      {
        name: 'corePassword',
        value: values.corePassword,
        missing: 'Enter the Core password for this username, or clear the username.',
      },
    ),
  };
}

/** The connection these values describe, ready to check and register. */
export function artemisConnection(f: ArtemisFields): ArtemisConnection {
  const pattern = patternOf(f);
  return {
    system: 'artemis',
    seedUrls: seedsOf(f).urls,
    credentials: f.username ? { username: f.username, password: f.password } : undefined,
    coreCredentials: f.coreUsername ? { username: f.coreUsername, password: f.corePassword } : undefined,
    tlsBundle: f.tlsBundle || undefined,
    managementUrlPattern: pattern || undefined,
  };
}

/** The form path of a field the server named in a refusal, such as `seedUrls[0]`, or null for one the form does not show. */
export function artemisFieldPath(field: string): string | null {
  const match = /^seedUrls\[(\d+)\]$/.exec(field);
  if (match) return Number(match[1]) === 0 ? 'seed' : `moreSeeds.${Number(match[1]) - 1}.url`;
  return field === 'managementUrlPattern' ? 'pattern' : null;
}
