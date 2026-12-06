// The one reactive story state (art direction 3.7): in memory only, a reload restarts the story.
import { inject, provide, reactive } from 'vue';

export interface Story {
  held: boolean;
  skipped: boolean;
}
const KEY = Symbol('story');

export function provideStory(): Story {
  const story = reactive<Story>({ held: false, skipped: false });
  provide(KEY, story);
  return story;
}

export function useStory(): Story {
  const story = inject<Story>(KEY);
  if (!story) throw new Error('useStory outside RoadHome');
  return story;
}
