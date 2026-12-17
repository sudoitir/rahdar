import type { ConnectorRow } from './connectApi.ts';

const STATE_WORD: Record<string, string> = {
  RUNNING: 'Running',
  PAUSED: 'Paused',
  FAILED: 'Failed',
  UNASSIGNED: 'Unassigned',
  STOPPED: 'Stopped',
  RESTARTING: 'Restarting',
  UNKNOWN: 'Unknown',
};

/** The worker's state in the case the words are keyed by: the API sends it in lower case. */
export const stateKey = (state: string): string => state.toUpperCase();

export const stateWord = (state: string): string => STATE_WORD[stateKey(state)] ?? state;

/** A failed state is a fault; one that is not running yet or is unknown is worth noticing; the rest stay quiet. */
export function stateTone(raw: string): 'neutral' | 'info' | 'warning' | 'danger' {
  const state = stateKey(raw);
  if (state === 'FAILED') return 'danger';
  if (state === 'RUNNING') return 'neutral';
  if (state === 'PAUSED' || state === 'STOPPED') return 'neutral';
  return 'warning';
}

/** "2 of 3 running", with the failed ones named so a bare ratio never hides them. */
export function tasksWords(c: Pick<ConnectorRow, 'tasksTotal' | 'tasksRunning' | 'tasksFailed'>): string {
  if (c.tasksTotal === 0) return 'No tasks';
  const failed = c.tasksFailed > 0 ? `, ${c.tasksFailed} failed` : '';
  return `${c.tasksRunning} of ${c.tasksTotal} running${failed}`;
}

/** The first line of a worker's error, which is a stack trace's headline. */
export const firstLine = (text: string | null | undefined): string => (text ? (text.split('\n')[0] ?? text) : '');

/**
 * What a connector's state reads as in a list: Connect calls a connector whose task failed running, which tells an
 * operator the wrong thing, so a running connector with a failed task says so.
 */
export function shownState(c: Pick<ConnectorRow, 'state' | 'tasksFailed'>): {
  word: string;
  tone: ReturnType<typeof stateTone>;
} {
  if (stateKey(c.state) === 'RUNNING' && c.tasksFailed > 0) return { word: 'Task failed', tone: 'danger' };
  return { word: stateWord(c.state), tone: stateTone(c.state) };
}

/** What a worker's failure says: its first line without the exception's package, which is noise beside the message. */
export function errorWords(text: string | null | undefined): string {
  const line = firstLine(text);
  return line.replace(/^(?:[\w$]+\.)+[\w$]*(?:Exception|Error)(?::\s*)?/, '') || line;
}

/** The last part of a class name: org.apache.kafka.connect.file.FileStreamSinkConnector is FileStreamSinkConnector. */
export const simpleClassName = (name: string): string => name.slice(name.lastIndexOf('.') + 1);
