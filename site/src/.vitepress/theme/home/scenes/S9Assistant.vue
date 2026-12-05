<script setup lang="ts">
import { s9 } from '../content';
</script>

<template>
  <section class="rd-section rd-s9" aria-labelledby="s9-h">
    <div class="rd-box rd-s9-grid">
      <div class="rd-copy">
        <h2 id="s9-h" class="rd-h2 rv" style="--i: 0">{{ s9.headline }}</h2>
        <p class="rd-body rv" style="--i: 1">{{ s9.body }}</p>
        <a class="rd-link rv" style="--i: 2" :href="s9.link.href">{{ s9.link.text }}</a>
      </div>
      <div class="rd-panel rd-transcript rv" style="--i: 2">
        <ol>
          <li v-for="(t, i) in s9.transcript" :key="i" class="rd-tline" :style="{ '--i': i }">
            <code class="rd-call">{{ t.call }}</code>
            <span class="rd-arrow" aria-hidden="true">→</span>
            <span class="rd-sr">{{ s9.returns }}</span>
            <span class="rd-res">
              <span v-if="t.held" class="rd-chip">{{ t.held }}</span>
              {{ t.result }}
            </span>
          </li>
        </ol>
      </div>
    </div>
  </section>
</template>
