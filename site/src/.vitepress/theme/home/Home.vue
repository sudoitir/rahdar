<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { assistant, close, cluster, header, hero, hold, no, systems } from './content';
import { AGENT, QUICKSTART, TRY } from './quickstart';
import SiteHeader from './chrome/SiteHeader.vue';
import SiteFooter from './chrome/SiteFooter.vue';
import CodeBlock from './parts/CodeBlock.vue';
import HoldButton from './parts/HoldButton.vue';
import ShotFrame from './parts/ShotFrame.vue';
import '../styles/home.css';

const sentinel = ref<HTMLElement | null>(null);
const scrolled = ref(false);
let head: IntersectionObserver | undefined;

onMounted(() => {
  head = new IntersectionObserver((entries) => (scrolled.value = !entries[entries.length - 1].isIntersecting));
  if (sentinel.value) head.observe(sentinel.value);
});
onBeforeUnmount(() => head?.disconnect());
</script>

<template>
  <div class="rd">
    <a class="rd-skip" href="#install">{{ header.skip }}</a>
    <span ref="sentinel" class="rd-top-sentinel" aria-hidden="true"></span>
    <SiteHeader :scrolled="scrolled" />
    <main>
      <section class="rd-box rd-hero" aria-labelledby="hero-h">
        <h1 id="hero-h">{{ hero.headline }}</h1>
        <div class="rd-hero-side">
          <p class="rd-lead">{{ hero.lead }}</p>
          <p class="rd-links">
            <a class="rd-link" href="#install">{{ hero.install }}</a>
            <span>{{ hero.licence }}</span>
          </p>
        </div>
        <div class="rd-try">
          <h2 class="rd-trylabel">{{ hero.tryLabel }}</h2>
          <CodeBlock :lines="[TRY]" :copy="hero.copy" :copied="hero.copied" />
          <p class="rd-note">{{ hero.needs }}</p>
          <h2 class="rd-trylabel">{{ hero.agentLabel }}</h2>
          <CodeBlock :lines="[AGENT]" :copy="hero.copy" :copied="hero.copied" />
          <p class="rd-note">{{ hero.agentNote }}</p>
        </div>
        <figure>
          <ShotFrame :id="hero.shot.id" :alt="hero.shot.alt" />
          <figcaption class="rd-note">{{ hero.caption }}</figcaption>
        </figure>
      </section>

      <section class="rd-box rd-section" aria-labelledby="cluster-h">
        <div class="rd-intro">
          <h2 id="cluster-h">{{ cluster.headline }}</h2>
          <div>
            <p>{{ cluster.body }}</p>
            <a class="rd-link" :href="cluster.link.href">{{ cluster.link.text }}</a>
          </div>
        </div>
        <ShotFrame :id="cluster.shot.id" :alt="cluster.shot.alt" />
      </section>

      <section class="rd-box rd-section rd-pair" aria-labelledby="hold-h">
        <div>
          <h2 id="hold-h">{{ hold.headline }}</h2>
          <p>{{ hold.body }}</p>
          <p class="rd-aside">{{ hold.aside }}</p>
        </div>
        <div class="rd-panel">
          <h3>{{ hold.previewTitle }}</h3>
          <dl class="rd-preview">
            <div v-for="[term, value] in hold.preview" :key="term">
              <dt>{{ term }}</dt>
              <dd>{{ value }}</dd>
            </div>
          </dl>
          <p class="rd-note">{{ hold.footnote }}</p>
          <HoldButton
            :label="hold.hold"
            :hint="hold.hint"
            :holding="hold.holding"
            :released="hold.released"
            :done="hold.done"
            :readout="hold.readout"
          />
        </div>
      </section>

      <section class="rd-box rd-section rd-pair" aria-labelledby="assistant-h">
        <div>
          <h2 id="assistant-h">{{ assistant.headline }}</h2>
          <p>{{ assistant.body }}</p>
          <a class="rd-link" :href="assistant.link.href">{{ assistant.link.text }}</a>
        </div>
        <ol class="rd-panel rd-transcript">
          <li v-for="t in assistant.transcript" :key="t.call">
            <code>{{ t.call }}</code>
            <span class="rd-sr">{{ assistant.returns }}</span>
            <span :class="{ 'rd-held': t.held }">{{ t.result }}</span>
          </li>
        </ol>
      </section>

      <section class="rd-box rd-section" aria-labelledby="systems-h">
        <h2 id="systems-h">{{ systems.headline }}</h2>
        <ul class="rd-systems">
          <li v-for="s in systems.items" :key="s.name">
            <h3>
              <a :href="s.href">{{ s.name }}</a>
            </h3>
            <p class="rd-version">{{ s.version }}</p>
            <p>{{ s.body }}</p>
          </li>
        </ul>
        <p class="rd-links rd-compare">
          <span>{{ systems.readLead }}</span>
          <a v-for="c in systems.read" :key="c.href" class="rd-link" :href="c.href">{{ c.text }}</a>
        </p>
        <p class="rd-links rd-compare">
          <span>{{ systems.compareLead }}</span>
          <a v-for="c in systems.compare" :key="c.href" class="rd-link" :href="c.href">{{ c.text }}</a>
        </p>
      </section>

      <section class="rd-box rd-section rd-pair" aria-labelledby="no-h">
        <h2 id="no-h">{{ no.headline }}</h2>
        <ul class="rd-no">
          <li v-for="[what, why] in no.items" :key="what">
            <strong>{{ what }}</strong> {{ why }}
          </li>
        </ul>
      </section>

      <section id="install" class="rd-box rd-section" tabindex="-1" aria-labelledby="close-h">
        <div class="rd-intro">
          <h2 id="close-h">{{ close.headline }}</h2>
          <p>{{ close.lead }}</p>
        </div>
        <CodeBlock :lines="QUICKSTART" :copy="hero.copy" :copied="hero.copied" />
        <p>{{ close.after }}</p>
        <p class="rd-note">{{ close.size }}</p>
        <p class="rd-links rd-actions">
          <a class="rd-btn" href="https://github.com/sudoitir/rahdar">{{ close.star }}</a>
          <a class="rd-link" :href="close.quickstart.href">{{ close.quickstart.text }}</a>
          <a class="rd-link" :href="close.kubernetes.href">{{ close.kubernetes.text }}</a>
          <a class="rd-link" :href="close.trust.href">{{ close.trust.text }}</a>
        </p>
      </section>
    </main>
    <SiteFooter />
  </div>
</template>
