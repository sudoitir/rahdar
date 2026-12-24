import { formatNumber } from '../../ui/number.ts';
import type { Chain, Check, Finding, Head } from './api.ts';

type Status = Check['status'];

/** The checks that say something about the trail; the others only say that they did not end. */
const VERDICTS: ReadonlySet<Status> = new Set(['VERIFIED', 'VERIFIED_WITHIN_RETENTION', 'INCOMPLETE', 'BROKEN']);
export const isVerdict = ({ status }: Check) => VERDICTS.has(status);

/** Its name in a list, one for each: no two read alike. */
export const STATUS_WORDS: Readonly<Record<Status, string>> = {
  RUNNING: 'Running',
  VERIFIED: 'Verified',
  VERIFIED_WITHIN_RETENTION: 'Verified within retention',
  INCOMPLETE: 'Incomplete',
  BROKEN: 'Broken',
  CANCELLED: 'Cancelled',
  FAILED: 'Did not finish',
};

export const counted = (n: number, one: string, many = `${one}s`) => `${formatNumber(n)} ${n === 1 ? one : many}`;

/** The verdict as a sentence. It says what was found, never that nobody touched the trail. */
export function verdictTitle({ status, findings }: Check): string {
  switch (status) {
    case 'VERIFIED':
      return 'Every record matches the chain';
    case 'VERIFIED_WITHIN_RETENTION':
      return 'Every record that can be checked matches the chain';
    case 'INCOMPLETE':
      return 'Part of the trail could not be checked';
    case 'BROKEN':
      return `${counted(findings, 'thing does', 'things do')} not match`;
    case 'FAILED':
      return 'This check did not finish';
    case 'CANCELLED':
      return 'This check was cancelled';
    default:
      return 'This check is running';
  }
}

export function verdictText({ status, entries, records }: Check): string {
  const older = 'Older ones were deleted by retention or came before the chain.';
  switch (status) {
    case 'VERIFIED':
      return 'It reaches from the first entry to the last one there was.';
    case 'VERIFIED_WITHIN_RETENTION':
      return older;
    case 'INCOMPLETE':
      return entries.checked > 0 ? 'What could be checked matches.' : 'No entry could be checked.';
    case 'BROKEN':
      return records.complete
        ? 'Somebody may have changed the audit trail outside this console.'
        : 'Somebody may have changed the chain itself, so the audit records were not compared.';
    default:
      return 'It says nothing about the trail.';
  }
}

export interface Reason {
  what: string;
  next: string;
}

/** What had to be there and could not be checked, each with what to do about it. */
export function reasonsOf({ status, entries, records, heads }: Check): Reason[] {
  if (status !== 'INCOMPLETE' && status !== 'BROKEN') return [];
  const found: Reason[] = [];
  if (entries.gaps > 0) {
    const lost = counted(entries.lostRecords, 'record');
    let what = `${lost} ${entries.lostRecords === 1 ? 'was' : 'were'} deleted before the chain had them.`;
    if (entries.gapsWithoutCount > 0) {
      what =
        entries.lostRecords > 0
          ? `At least ${lost} were deleted before the chain had them.`
          : 'An unknown number of records was deleted before the chain had them.';
    }
    found.push({
      what,
      next: 'The chain was off or far behind then. They can never be proven. This stays until retention removes these entries.',
    });
  }
  if (records.notChained > 0) {
    found.push({
      what: `${counted(records.notChained, 'record has', 'records have')} no entry yet.`,
      next: 'The chain was behind or off. Check again once it has caught up.',
    });
  }
  if (records.notProvable > 0) {
    found.push({
      what: `For ${counted(records.notProvable, 'record')} nobody can say whether ${records.notProvable === 1 ? 'it is' : 'they are'} as written.`,
      next: 'A clean-up that has no entry yet looks like this. Check again once the chain has caught up. If it stays, an outcome came more than a week late, or somebody changed or deleted a record.',
    });
  }
  if (heads.tooOld > 0) {
    found.push({
      what: `${counted(heads.tooOld, 'saved head is', 'saved heads are')} older than the oldest entry.`,
      next: 'Compare with a newer one.',
    });
  }
  return found;
}

/** What a finding is about, which decides where to look next. */
export function findingKind({ code }: Finding): 'head' | 'chain' | 'record' {
  switch (code) {
    case 'HEAD_BEYOND':
    case 'HEAD_DIFFERS':
      return 'head';
    case 'ENTRY_MISSING':
    case 'LINK_BROKEN':
    case 'ENTRY_CHANGED':
    case 'NEWEST_MISSING':
    case 'HEAD_CHANGED':
      return 'chain';
    default:
      return 'record';
  }
}

/** What to do about a finding, in order. */
export function stepsFor(finding: Finding): string[] {
  const keep = 'Copy the database before anything else changes it, and keep the chain on.';
  if (finding.code === 'RECORD_REPEATED') {
    return [
      keep,
      `Compare every audit record with the id ${finding.auditEventId} with a backup, or with a system that receives the audit trail. The console writes an id once, so one of them was added.`,
      'Find out who had write access to the database.',
    ];
  }
  switch (findingKind(finding)) {
    case 'head':
      return [
        'Make sure that the saved head is of this installation and was copied whole.',
        'Ask whether the database was restored from a backup since. That ends the chain early.',
        `Otherwise somebody rewrote or cut the chain. ${keep}`,
      ];
    case 'chain':
      return [
        keep,
        `Compare entry ${finding.entry} and those after it with a backup from before.`,
        'Find out who had write access to the database. This console never changes an entry.',
      ];
    default:
      return [
        keep,
        finding.auditEventId == null
          ? 'Compare the records around it with a backup.'
          : `Compare audit record ${finding.auditEventId} with a backup, or with a system that receives the audit trail.`,
        'Find out who had write access to the database. This console never changes a finished record.',
      ];
  }
}

/** What the check cannot say about the end of the chain. The heads that matched change that, up to them. */
export function headText({ heads }: Check): string {
  if (heads.matched > 0) {
    return `${counted(heads.matched, 'saved head matches', 'saved heads match')}: up to ${heads.matched === 1 ? 'it' : 'the newest of them'}, the chain was not written anew.`;
  }
  return 'Compared with no saved head. So it does not show whether the newest entries were removed with their records, or the whole chain was written anew.';
}

/** How long a record may wait for its entry before somebody has to look; a verification allows the same. */
const LATE_MS = 10 * 60_000;

export type Standing = 'never' | 'off' | 'failing' | 'behind' | 'on';

/** How the chain itself stands, whatever a check said. */
export function standingOf(chain: Chain, now: number): Standing {
  if (!chain.running) return chain.headEntry === 0 && !chain.switchedAt ? 'never' : 'off';
  const late = chain.waitingSince != null && now - Date.parse(chain.waitingSince) > LATE_MS;
  if (chain.failures > 0) return 'failing';
  return late ? 'behind' : 'on';
}

/** An earlier check that found something, which a later one without a finding does not take back. */
export function earlierFinding(checks: readonly Check[], shown: Check): Check | undefined {
  if (shown.status === 'BROKEN') return undefined;
  const older = checks.slice(checks.findIndex(({ id }) => id === shown.id) + 1);
  return older.find(
    ({ status, finding }) =>
      status === 'BROKEN' && !(shown.heads.matched > 0 && finding && findingKind(finding) === 'head'),
  );
}

/** A head as one line, which `readHeads` takes back. */
export const headLine = ({ headEntry, headHash }: Pick<Chain, 'headEntry' | 'headHash'>) => `${headEntry} ${headHash}`;

const MAX_HEADS = 1000;

/** Saved heads, one on each line: a number and a hash. What follows them, such as a date, is let be. */
export function readHeads(text: string): { heads: Head[]; problem?: string } {
  const heads: Head[] = [];
  for (const [i, line] of text.split('\n').entries()) {
    if (!line.trim()) continue;
    const [number = '', hash = ''] = line.trim().split(/\s+/);
    const entry = Number(number.replace(/(?:^#)|[,:;]/g, ''));
    if (!Number.isSafeInteger(entry) || entry < 1) {
      return { heads: [], problem: `Line ${i + 1} does not start with the number of an entry.` };
    }
    if (!/^[0-9a-f]{64}$/i.test(hash)) {
      return {
        heads: [],
        problem: `Line ${i + 1} needs the whole hash after the number, 64 characters of 0-9 and a-f.`,
      };
    }
    heads.push({ entry, hash: hash.toLowerCase() });
  }
  if (heads.length === 0) return { heads, problem: 'Paste at least one saved head.' };
  if (heads.length > MAX_HEADS) return { heads: [], problem: `At most ${formatNumber(MAX_HEADS)} heads at a time.` };
  return { heads };
}
