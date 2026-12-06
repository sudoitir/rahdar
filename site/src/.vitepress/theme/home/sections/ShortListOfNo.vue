<script setup lang="ts">
import { no } from '../content';
</script>

<template>
  <section class="rd-section rd-no" aria-labelledby="sd-h">
    <div class="rd-box">
      <h2 id="sd-h" class="rd-h2s rv">{{ no.headline }}</h2>
      <div class="rd-nogroups">
        <div v-for="g in no.groups" :key="g.title" class="rv">
          <h3>{{ g.title }}</h3>
          <ul>
            <li v-for="(it, i) in g.items" :key="i"><strong>{{ it[0] }}</strong>{{ it[1] }}</li>
          </ul>
        </div>
      </div>
    </div>
  </section>
</template>
