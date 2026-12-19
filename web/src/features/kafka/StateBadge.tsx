import { StatusBadge } from '../../ui/StatusBadge.tsx';
import { shownState } from './connectWords.ts';

export const StateBadge = ({ state, tasksFailed = 0 }: Readonly<{ state: string; tasksFailed?: number }>) => {
  const { word, tone } = shownState({ state, tasksFailed });
  return <StatusBadge tone={tone}>{word}</StatusBadge>;
};
