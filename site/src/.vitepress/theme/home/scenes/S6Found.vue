<script setup lang="ts">
import { s6 } from '../content';

function tokens(line: string): { t: string; k: 'kw' | 'lit' | 'txt' }[] {
  return line
    .split(/(SELECT|FROM|WHERE|LIMIT|'[^']*')/)
    .filter(Boolean)
    .map((t) => ({ t, k: /^(SELECT|FROM|WHERE|LIMIT)$/.test(t) ? 'kw' : t.startsWith("'") ? 'lit' : 'txt' }));
}
const chars = s6.query.join(' ').length;
</script>

<template>
  <section class="rd-scene rd-s6" data-scene="6" aria-labelledby="s6-h">
    <div class="rd-lane" data-lane></div>
    <div class="rd-stage">
      <h2 id="s6-h" class="rd-h2 rv" style="--i: 0">{{ s6.headline }}</h2>
      <div class="rd-console rv" style="--i: 1">
        <pre class="rd-query" aria-label="Query" :style="{ '--n': chars }"><code><span v-for="(l, i) in s6.query" :key="i" class="rd-q-line"><template v-for="(p, j) in tokens(l)" :key="j"><b v-if="p.k === 'kw'">{{ p.t }}</b><i v-else-if="p.k === 'lit'">{{ p.t }}</i><template v-else>{{ p.t }}</template></template></span></code></pre>
        <p class="rd-cost beat">{{ s6.cost }}</p>
        <p class="rd-result beat"><span v-for="(v, i) in s6.result" :key="i">{{ v }}</span></p>
        <span class="rd-qstop" data-stop="6"></span>
      </div>
      <p class="rd-body rv" style="--i: 2">{{ s6.body }}</p>
      <a class="rd-link rv" style="--i: 3" :href="s6.link.href">{{ s6.link.text }}</a>
    </div>
    <p class="rd-sr">{{ s6.sr }}</p>
  </section>
</template>
