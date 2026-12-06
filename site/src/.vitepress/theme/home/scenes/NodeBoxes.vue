<script setup lang="ts">
// Three RabbitMQ nodes. `state` is fixed for the still pair; `live` animates between both states.
import { s4 } from '../content';

defineProps<{ state?: 'raised' | 'cleared'; live?: boolean }>();
</script>

<template>
  <div class="rd-nodes" :class="[live ? 'is-live' : 'is-' + state]">
    <div v-for="n in s4.nodes" :key="n.name" class="rd-node" :class="{ 'is-alarm': n.alarm }">
      <p class="rd-node-name">{{ n.name }}</p>
      <p v-if="!n.alarm" class="rd-node-state">{{ n.state }}</p>
      <p v-else class="rd-node-state rd-node-flip">
        <span class="rd-st-alarm">{{ n.state }}</span>
        <span class="rd-st-ok">Running</span>
      </p>
      <p v-if="n.extra" class="rd-node-extra">{{ n.extra }}</p>
    </div>
  </div>
</template>
