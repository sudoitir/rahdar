import { SectionDescription } from '../../ui/Section.tsx';
import { McpConnectionPanel } from './McpConnectionPanel.tsx';

/** Account section: how to point an assistant at this instance. */
export function McpSection() {
  return (
    <>
      <SectionDescription>Point an assistant at this instance.</SectionDescription>
      <McpConnectionPanel />
    </>
  );
}
